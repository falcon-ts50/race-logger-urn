package io.github.falconts50.racelogger.infrastructure.persistence;

/** On-disk recording headers. The format travels with the CSV across libraries and simulator profiles. */
public enum RecordingCsvFormat {
    RALLY(""), EVO(",evo_wheel_fl_rad_s,evo_wheel_fr_rad_s,evo_wheel_rl_rad_s,evo_wheel_rr_rad_s");

    private final String header;
    RecordingCsvFormat(String suffix) {
        header = "elapsed_ns,packet_id,gas,brake,fuel,gear_raw,rpm,steering_raw,speed_kmh" + suffix;
    }

    public String header() { return header; }
}
