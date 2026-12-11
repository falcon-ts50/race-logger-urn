package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.TelemetryFrame;

import java.io.BufferedWriter;
import java.io.IOException;

/** On-disk recording headers. The format travels with the CSV across libraries and simulator profiles. */
public enum RecordingCsvFormat {
    RALLY(""), EVO(",evo_wheel_fl_rad_s,evo_wheel_fr_rad_s,evo_wheel_rl_rad_s,evo_wheel_rr_rad_s"),
    EVO_DIAGNOSTIC(",evo_wheel_fl_rad_s,evo_wheel_fr_rad_s,evo_wheel_rl_rad_s,evo_wheel_rr_rad_s"
            + ",evo_graphics_packet_id,evo_status,evo_completed_laps,evo_current_lap_ms,evo_last_lap_ms"
            + ",evo_current_km,evo_npos,evo_car_location,evo_in_pit_box,evo_in_pit_lane"
            + ",evo_abs_active,evo_abs_level,evo_valid_lap,evo_acc_gx,evo_acc_gy,evo_acc_gz"
            + ",evo_candidate_slot0_x,evo_candidate_slot0_y,evo_candidate_slot0_z"),
    EVO_EXTENDED(",evo_wheel_fl_rad_s,evo_wheel_fr_rad_s,evo_wheel_rl_rad_s,evo_wheel_rr_rad_s"
            + ",evo_graphics_packet_id,evo_status,evo_completed_laps,evo_current_lap_ms,evo_last_lap_ms"
            + ",evo_current_km,evo_npos,evo_car_location,evo_in_pit_box,evo_in_pit_lane"
            + ",evo_abs_active,evo_abs_level,evo_valid_lap,evo_acc_gx,evo_acc_gy,evo_acc_gz"
            + ",evo_candidate_slot0_x,evo_candidate_slot0_y,evo_candidate_slot0_z"
            + ",evo_tyre_pressure_fl_psi,evo_tyre_pressure_fr_psi,evo_tyre_pressure_rl_psi,evo_tyre_pressure_rr_psi"
            + ",evo_tyre_core_fl_c,evo_tyre_core_fr_c,evo_tyre_core_rl_c,evo_tyre_core_rr_c"
            + ",evo_slip_ratio_fl,evo_slip_ratio_fr,evo_slip_ratio_rl,evo_slip_ratio_rr,evo_tc_active");

    private final String header;
    RecordingCsvFormat(String suffix) {
        header = "elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh" + suffix;
    }

    public void write(BufferedWriter writer, long elapsedNanos, TelemetryFrame f) throws IOException {
        writer.write(elapsedNanos + "," + f.unsignedPacketId() + "," + f.gas() + "," + f.brake()
                + "," + f.fuel() + "," + f.gearRaw() + "," + f.rpm() + "," + f.steeringRaw() + "," + f.speedKmh());
        if (this == EVO || this == EVO_DIAGNOSTIC || this == EVO_EXTENDED) {
            var wheels = f.wheelSpeeds();
            if (wheels == null) {
                writer.write(",,,,");
            } else {
                wheel(writer, wheels.frontLeft());
                wheel(writer, wheels.frontRight());
                wheel(writer, wheels.rearLeft());
                wheel(writer, wheels.rearRight());
            }
        }
        if (this == EVO_DIAGNOSTIC || this == EVO_EXTENDED) {
            var e = f.evoDiagnostics();
            if (e == null) {
                writer.write(",".repeat(19));
            } else {
                writer.write("," + e.graphicsPacketId() + "," + e.status() + "," + e.completedLaps()
                        + "," + e.currentLapTimeMs() + "," + e.lastLapTimeMs());
                decimal(writer, e.currentKm());
                decimal(writer, e.normalizedPosition());
                writer.write("," + e.carLocation() + "," + (e.inPitBox() ? 1 : 0)
                        + "," + (e.inPitLane() ? 1 : 0) + "," + (e.absActive() ? 1 : 0)
                        + "," + e.absLevel() + "," + (e.validLap() ? 1 : 0));
                decimal(writer, e.accGx()); decimal(writer, e.accGy()); decimal(writer, e.accGz());
                decimal(writer, e.candidateCarX()); decimal(writer, e.candidateCarY());
                decimal(writer, e.candidateCarZ());
            }
        }
        if (this == EVO_EXTENDED) {
            var tyre = f.evoTyres();
            if (tyre == null) {
                writer.write(",".repeat(13));
            } else {
                wheelReadings(writer, tyre.pressurePsi());
                wheelReadings(writer, tyre.coreTempC());
                wheelReadings(writer, tyre.slipRatio());
                writer.write(tyre.tcActive() ? ",1" : ",0");
            }
        }
        writer.newLine();
    }

    private static void wheelReadings(BufferedWriter writer, TelemetryFrame.WheelValues values) throws IOException {
        if (values == null) {
            writer.write(",,,,");
            return;
        }
        decimal(writer, values.frontLeft());
        decimal(writer, values.frontRight());
        decimal(writer, values.rearLeft());
        decimal(writer, values.rearRight());
    }

    private static void decimal(BufferedWriter writer, float value) throws IOException {
        writer.write(',');
        if (Float.isFinite(value)) writer.write(Float.toString(value));
    }

    private static void wheel(BufferedWriter writer, float radiansPerSecond) throws IOException {
        writer.write(',');
        if (Float.isFinite(radiansPerSecond)) writer.write(Float.toString(radiansPerSecond));
    }

    public String header() { return header; }
}
