package io.github.falconts50.racelogger.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Optional descriptive labels, kept separate from file-name escaping and physics samples. */
public record SessionMetadata(String track, String car, Origin trackOrigin, Origin carOrigin,
                              TyreLabels tyres, @JsonInclude(JsonInclude.Include.NON_NULL) SteeringSettings simulatorSteering,
                              @JsonInclude(JsonInclude.Include.NON_EMPTY) String nickname) {
    public static final int MAX_NICKNAME_LENGTH = 32;
    // The manual override is one field. EVO can supply two such fields separated by one space.
    private static final int MAX_DRIVER_NAME_LENGTH = 2 * MAX_NICKNAME_LENGTH + 1;

    /** Lock-to-lock range in the simulator profile at capture time. The car may have a smaller soft stop. */
    public record SteeringSettings(int rangeDegrees, boolean softLock) {
        public SteeringSettings {
            if (rangeDegrees < 80 || rangeDegrees > 4000) throw new IllegalArgumentException("Invalid steering range");
        }
    }

    public SessionMetadata withSimulatorSteering(SteeringSettings settings) {
        return new SessionMetadata(track, car, trackOrigin, carOrigin, tyres, settings, nickname);
    }

    public SessionMetadata withNickname(String name) {
        return new SessionMetadata(track, car, trackOrigin, carOrigin, tyres, simulatorSteering, name);
    }

    /** Verbatim simulator designations. A generic name may describe a category only. */
    public record TyreLabels(String name, String front, String rear) {
        public TyreLabels {
            name = normalize(name);
            front = normalize(front);
            rear = normalize(rear);
        }

        public boolean empty() { return name.isEmpty() && front.isEmpty() && rear.isEmpty(); }
    }

    public SessionMetadata(String track, String car, Origin trackOrigin, Origin carOrigin) {
        this(track, car, trackOrigin, carOrigin, null, null);
    }

    public SessionMetadata(String track, String car, Origin trackOrigin, Origin carOrigin,
                           TyreLabels tyres, SteeringSettings simulatorSteering) {
        this(track, car, trackOrigin, carOrigin, tyres, simulatorSteering, "");
    }

    public SessionMetadata withTyres(String name, String front, String rear) {
        return new SessionMetadata(track, car, trackOrigin, carOrigin, new TyreLabels(name, front, rear),
                simulatorSteering, nickname);
    }

    private static final int MAX_NAME_LENGTH = 128;
    private static final SessionMetadata UNKNOWN = new SessionMetadata("", "", Origin.UNKNOWN, Origin.UNKNOWN);

    public enum Origin { SIMULATOR, USER, UNKNOWN }

    public SessionMetadata {
        if (tyres != null && tyres.empty()) tyres = null;
        track = normalize(track);
        car = normalize(car);
        nickname = normalize(nickname);
        if (nickname.length() > MAX_DRIVER_NAME_LENGTH) nickname = "";
        trackOrigin = track.isEmpty() || trackOrigin == null ? Origin.UNKNOWN : trackOrigin;
        carOrigin = car.isEmpty() || carOrigin == null ? Origin.UNKNOWN : carOrigin;
    }

    public static SessionMetadata unknown() {
        return UNKNOWN;
    }

    public static SessionMetadata fromSimulator(String track, String car) {
        return new SessionMetadata(track, car, Origin.SIMULATOR, Origin.SIMULATOR);
    }

    public SessionMetadata withOverrides(String track, String car) {
        String suppliedTrack = normalize(track);
        String suppliedCar = normalize(car);
        return new SessionMetadata(suppliedTrack.isEmpty() ? this.track : suppliedTrack,
                suppliedCar.isEmpty() ? this.car : suppliedCar,
                suppliedTrack.isEmpty() ? trackOrigin : Origin.USER,
                suppliedCar.isEmpty() ? carOrigin : Origin.USER, tyres, simulatorSteering, nickname);
    }

    private static String normalize(String value) {
        if (value == null || value.length() > MAX_NAME_LENGTH) return "";
        // Do not turn malformed UTF-16, line breaks or invisible format controls into a plausible label.
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            int type = Character.getType(codePoint);
            if (type == Character.CONTROL || type == Character.FORMAT || type == Character.SURROGATE
                    || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                    || type == Character.UNASSIGNED) return "";
            offset += Character.charCount(codePoint);
        }
        if (value.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))) return "";
        return value.strip();
    }
}
