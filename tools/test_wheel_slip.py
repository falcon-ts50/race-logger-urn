import base64
import csv
from dataclasses import replace
import io
import json
from pathlib import Path
import struct
import tempfile
import unittest

from wheel_slip import Frame, analyze, calibrate, paths, samples, verify_compact_pair


def frame(t, **changes):
    base = Frame(t, round(t * 1000), 72.0, 0.0, 20.0, 0.0, 0.0, 0.0,
                 (50.0, 60.0, 70.0, 80.0))
    return replace(base, **changes)


class WheelSlipTest(unittest.TestCase):
    def test_mismatched_recordings_cannot_join(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            primary, sidecar = folder / "run.csv", folder / "run-channels.csv"
            status = dict(state="COMPLETED", fileName=sidecar.name, recordingId="capture-A")
            sidecar.with_suffix(".json").write_text(json.dumps(dict(
                schemaVersion=1, simulator="AC_RALLY", layout="acr-0.7-candidate-v1", status=status,
                recordingId="capture-A", primaryFileName=primary.name, recordingStartedAt="t")))
            diagnostics = folder / "run-diagnostics.json"
            report = dict(recordingId="capture-A", startedAt="t", recording=dict(state="COMPLETED"))
            diagnostics.write_text(json.dumps(report))
            verify_compact_pair(sidecar, primary)
            for field in ("recordingId", "startedAt"):
                diagnostics.write_text(json.dumps(dict(report, **{field: "different"})))
                with self.assertRaisesRegex(ValueError, "matching finalized"):
                    verify_compact_pair(sidecar, primary)

    def test_calibration_uses_eligible_rolling_samples_only(self):
        rolling = [frame(i / 50) for i in range(25)]
        invalid = [None, frame(1, brake=0.3), frame(2, gas=1.0), frame(3, vx=10),
                   frame(4, vz=-20.0), frame(5, omega=(0, 0, 0, 0))]
        radii, count = calibrate(rolling + invalid)
        self.assertEqual(count, 25)
        self.assertEqual(radii, [20 / w for w in rolling[0].omega])
        with self.assertRaisesRegex(ValueError, "only 24"):
            calibrate(rolling[:-1] + invalid)

    def test_events_stop_at_invalid_pages_gaps_and_corners(self):
        braking = dict(brake=1.0, omega=(0, 50, 50, 50))
        frames = [frame(t, **braking) for t in (0, .04, .08)]
        frames += [None, frame(.10, **braking), frame(.12, **braking)]
        frames += [frame(.3, **braking), frame(.34, **braking), frame(.38, **braking)]
        frames += [frame(.40, vx=8, **braking)]
        frames += [frame(t, **braking) for t in (.42, .46, .50, .54)]
        output = io.StringIO()
        analyze(frames, [.4] * 4, csv.writer(output))
        self.assertEqual(list(csv.reader(io.StringIO(output.getvalue())))[1:],
                         [["0", "0.420", "0.540", "1.000"]])

    def test_raw_and_compact_align_to_primary_clock(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            primary = folder / "run.csv"
            primary.write_text("elapsed_ns,gas,brake,steering_raw\n5000000,0,1,0\n")
            with self.assertRaisesRegex(ValueError, "no compact channels"):
                paths(primary)
            payload = bytearray(800)
            struct.pack_into("<iff", payload, 0, 42, 0, 1)
            struct.pack_into("<f", payload, 28, 72)
            struct.pack_into("<4f", payload, 104, 0, 1, 2, 3)
            struct.pack_into("<f", payload, 576, 20)
            raw = folder / "run-probe.csv"
            raw.write_text("page,packet_stable,read_start_elapsed_ns,read_end_elapsed_ns,byte_count,raw_base64\n"
                           + "physics,true,5900000,6100000,800," + base64.b64encode(payload).decode() + "\n")
            compact = folder / "run-channels.csv"
            compact.write_text("page,valid,read_start_ns,read_end_ns,packet_id,speed_kmh,local_vx,local_vz,"
                               "wheel_omega_0,wheel_omega_1,wheel_omega_2,wheel_omega_3\n"
                               "physics,true,5900000,6100000,42,72,0,20,0,1,2,3\n"
                               "physics,true,6900000,7100000,42,72,0,20,0,1,2,3\n"
                               "physics,true,60000000,62000000,89,72,0,20,0,1,2,3\n")
            self.assertEqual(paths(primary), (compact, primary))
            raw_frames = list(samples(*paths(raw)))
            compact_frames = list(samples(*paths(primary)))
            self.assertEqual(compact_frames, raw_frames + [None])
            self.assertEqual(raw_frames[0], frame(.006, packet=42, brake=1, omega=(0, 1, 2, 3)))


if __name__ == "__main__":
    unittest.main()
