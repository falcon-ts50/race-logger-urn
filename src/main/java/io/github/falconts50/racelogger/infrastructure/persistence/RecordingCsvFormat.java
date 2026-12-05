package io.github.falconts50.racelogger.infrastructure.persistence;

import io.github.falconts50.racelogger.domain.TelemetryFrame;

import java.io.BufferedWriter;
import java.io.IOException;

/** On-disk recording headers. The format travels with the CSV across libraries and simulator profiles. */
public enum RecordingCsvFormat {
    RALLY(""), EVO(",evo_wheel_fl_rad_s,evo_wheel_fr_rad_s,evo_wheel_rl_rad_s,evo_wheel_rr_rad_s");

    private final String header;
    RecordingCsvFormat(String suffix) {
        header = "elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh" + suffix;
    }

    public void write(BufferedWriter writer, long elapsedNanos, TelemetryFrame f) throws IOException {
        writer.write(elapsedNanos + "," + f.unsignedPacketId() + "," + f.gas() + "," + f.brake()
                + "," + f.fuel() + "," + f.gearRaw() + "," + f.rpm() + "," + f.steeringRaw() + "," + f.speedKmh());
        if (this == EVO) {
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
        writer.newLine();
    }

    private static void wheel(BufferedWriter writer, float radiansPerSecond) throws IOException {
        writer.write(',');
        if (Float.isFinite(radiansPerSecond)) writer.write(Float.toString(radiansPerSecond));
    }

    public String header() { return header; }
}
