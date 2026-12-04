"""Offline Rally wheel under-rotation experiment. See docs/WHEEL-SLIP.md."""
import argparse
import base64
import csv
import json
import math
from contextlib import ExitStack
from dataclasses import dataclass
from pathlib import Path
from random import Random
from statistics import median
import struct
import sys


WHEELS = range(4)
MAX_GAP = 0.060
MIN_DURATION = 0.100


@dataclass(frozen=True)
class Frame:
    time: float
    packet: int
    speed: float
    vx: float
    vz: float
    gas: float
    brake: float
    steer: float
    omega: tuple

    def straight(self):
        return self.vz >= 10 and abs(self.vx) <= 0.1 * self.vz and abs(self.steer) <= 0.15


def paths(path):
    for suffix in ("-probe.csv", "-channels.csv"):
        if path.name.endswith(suffix):
            return path, path.with_name(path.name.removesuffix(suffix) + ".csv")
    for suffix in ("-channels.csv", "-probe.csv"):
        sidecar = path.with_name(path.stem + suffix)
        if path.suffix.lower() == ".csv" and path.is_file() and sidecar.is_file():
            return sidecar, path
    raise ValueError("this recording has no compact channels or raw Channels sidecar")


def verify_compact_pair(sidecar, primary):
    # Raw probe observations contain their own controls. Only compact reads join two files.
    if sidecar.name.endswith("-channels.csv"):
        summary = json.loads(sidecar.with_suffix(".json").read_text(encoding="utf-8-sig"))
        diagnostics = json.loads(primary.with_name(primary.stem + "-diagnostics.json").read_text(encoding="utf-8-sig"))
        status = summary["status"]
        if (summary["schemaVersion"] != 1 or summary["simulator"] != "AC_RALLY"
                or summary["layout"] != "acr-0.7-candidate-v1" or status["state"] not in ("COMPLETED", "PARTIAL")
                or status["fileName"] != sidecar.name or summary["primaryFileName"] != primary.name
                or summary["recordingStartedAt"] != diagnostics["startedAt"]
                or diagnostics["recording"]["state"] != "COMPLETED"
                or not (status["recordingId"] == summary["recordingId"] == diagnostics["recordingId"])):
            raise ValueError("compact channels and primary recording must be a matching finalized Rally pair")
        if status["state"] == "PARTIAL":
            print(f"{sidecar.name}: analyzing the saved prefix of a partial channel recording", file=sys.stderr)


def primary_controls(stream):
    previous = -1
    for r in csv.DictReader(stream):
        if None in r or None in r.values():
            raise ValueError("incomplete primary CSV row")
        t = int(r["elapsed_ns"])
        if t < previous:
            raise ValueError("primary timestamps are out of order")
        previous = t
        yield t, (float(r["gas"]), float(r["brake"]), float(r["steering_raw"]))


def samples(sidecar, primary):
    compact = sidecar.name.endswith("-channels.csv")
    with ExitStack() as stack:
        rows = csv.DictReader(stack.enter_context(sidecar.open(encoding="utf-8-sig", newline="")))
        if compact:
            controls = primary_controls(stack.enter_context(primary.open(encoding="utf-8-sig", newline="")))
            before, after = None, next(controls, None)
        previous_ns, last_packet = -1, None
        for r in rows:
            if None in r or None in r.values():
                raise ValueError("incomplete channel CSV row")
            if r["page"] != "physics":
                continue
            start, end = (int(r[c]) for c in (("read_start_ns", "read_end_ns") if compact else
                                              ("read_start_elapsed_ns", "read_end_elapsed_ns")))
            ns = (start + end) // 2
            if start < 0 or end < start or ns < previous_ns:
                raise ValueError("invalid physics read interval or timestamp order")
            previous_ns = ns
            if r["valid" if compact else "packet_stable"] != "true":
                last_packet = None
                yield None
                continue
            if compact:
                while after and after[0] < ns:
                    before, after = after, next(controls, None)
                nearby = [p for p in (before, after) if p and abs(p[0] - ns) <= 10_000_000]
                columns = ["speed_kmh", "local_vx", "local_vz", *(f"wheel_omega_{i}" for i in WHEELS)]
                if not nearby or any(r[col] == "" for col in columns):
                    yield None
                    continue
                gas, brake, steer = min(nearby, key=lambda p: abs(p[0] - ns))[1]
                speed, vx, vz, *omega = (float(r[col]) for col in columns)
                packet = int(r["packet_id"])
            else:
                data = base64.b64decode(r["raw_base64"], validate=True)
                if int(r["byte_count"]) != 800 or len(data) != 800:
                    raise ValueError("expected an 800-byte Rally physics page")
                packet, gas, brake = struct.unpack_from("<iff", data)
                steer, speed = struct.unpack_from("<ff", data, 24)
                omega = struct.unpack_from("<4f", data, 104)
                vx, _, vz = struct.unpack_from("<3f", data, 568)
            if packet == last_packet:
                continue
            last_packet = packet
            if not all(math.isfinite(v) for v in (speed, vx, vz, gas, brake, steer, *omega)):
                yield None
            else:
                yield Frame(ns / 1e9, packet, speed, vx, vz, gas, brake, steer, tuple(omega))


def calibrate(frames):
    # Deterministic reservoir gives every qualifying frame the same inclusion probability.
    pool, count = [], 0
    rng = Random(0)
    for f in frames:
        if f and f.straight() and f.brake < 0.02 and f.gas < 0.4 and min(f.omega) > 1:
            count += 1
            ratios = tuple(f.vz / w for w in f.omega)
            if len(pool) < 4096:
                pool.append(ratios)
            else:
                index = rng.randrange(count)
                if index < len(pool):
                    pool[index] = ratios
    if count < 25:
        raise ValueError(f"only {count} calibration samples (25 required in straight, lightly loaded running)")
    return [median(r) for r in zip(*pool)], count


def analyze(frames, radius, events, timeline=None):
    # Track each index separately: a candidate can end at a different time at each wheel.
    pending = [None] * 4
    previous = None
    events.writerow(["wheel_index", "start_s", "end_s", "peak_underrotation_fraction"])

    def finish(i):
        event = pending[i]
        if event and event[1] - event[0] >= MIN_DURATION - 1e-9:
            events.writerow([i, *[f"{x:.3f}" for x in event]])
        pending[i] = None

    if timeline:
        timeline.writerow(["time_s", "speed_kmh", "brake", "local_vz_mps",
                           *(f"omega_{i}_raw" for i in WHEELS), *(f"underrotation_{i}" for i in WHEELS)])
    for f in frames:
        if not f or (previous and (f.time - previous.time > MAX_GAP or f.packet < previous.packet)):
            for i in WHEELS:
                finish(i)
        previous = f
        if not f:
            continue
        slip = [1 - abs(w) * r / f.vz for w, r in zip(f.omega, radius)] if f.straight() else []
        if timeline:
            timeline.writerow([f"{f.time:.6f}", f.speed, f.brake, f.vz, *f.omega,
                               *(round(v, 4) for v in slip)] + ([] if slip else [""] * 4))
        for i in WHEELS:
            if slip and f.brake >= 0.5 and slip[i] >= 0.6:
                event = pending[i]
                pending[i] = (event[0], f.time, max(event[2], slip[i])) if event else (f.time, f.time, slip[i])
            else:
                finish(i)
    for i in WHEELS:
        finish(i)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("recording", type=Path, help="primary CSV or its -probe.csv / -channels.csv")
    parser.add_argument("--calibration", type=Path, help="same car and tyre setup with a longer coast")
    parser.add_argument("--samples", type=Path, help="create a synchronized CSV for plotting (new path)")
    args = parser.parse_args()
    try:
        sidecar, primary = paths(args.recording)
        reference = paths(args.calibration) if args.calibration else (sidecar, primary)
        for pair in {(sidecar, primary), reference}:
            verify_compact_pair(*pair)
        radius, n = calibrate(samples(*reference))
        print(f"Calibration: {n} samples; effective radii 0..3 (assuming rad/s): "
              + ", ".join(f"{r:.3f}" for r in radius) + " m", file=sys.stderr)
        with ExitStack() as stack:
            timeline = None
            if args.samples:
                timeline = csv.writer(stack.enter_context(args.samples.open("x", encoding="utf-8", newline="")))
            analyze(samples(sidecar, primary), radius, csv.writer(sys.stdout, lineterminator="\n"), timeline)
    except (OSError, ValueError, TypeError, csv.Error, KeyError, struct.error) as exc:
        parser.exit(2, f"wheel_slip: {exc}\n")


if __name__ == "__main__":
    main()
