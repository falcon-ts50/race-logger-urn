package io.github.falconts50.racelogger.infrastructure.mobile;

import java.io.IOException;
import java.util.function.BooleanSupplier;

import static io.github.falconts50.racelogger.infrastructure.mobile.MobileZip.*;

/** Fixed-width UTF-8 CSV from ArchiveExporter. A quoted event detail can contain newlines. */
final class MobileCsv {
    private MobileCsv() { }

    @FunctionalInterface interface Row { void accept(String[] cells) throws IOException; }

    static void parse(String csv, String header, BooleanSupplier cancelled, Row handler) throws IOException {
        var cells = new String[header.split(",").length];
        boolean first = true;
        int offset = 0;
        while (offset < csv.length()) {
            idle(cancelled);
            for (int i = 0; i < cells.length; i++) {
                int start = offset;
                if (offset < csv.length() && csv.charAt(offset) == '"') {
                    offset++;
                    while (true) {
                        check(offset < csv.length() && offset - start <= 8192, "Invalid quoted field");
                        if (csv.charAt(offset++) != '"') continue;
                        if (offset >= csv.length() || csv.charAt(offset) != '"') break;
                        offset++;
                    }
                    cells[i] = csv.substring(start + 1, offset - 1).replace("\"\"", "\"");
                } else {
                    while (offset < csv.length()) {
                        char c = csv.charAt(offset);
                        if (c == ',' || c == '\n' || c == '\r') break;
                        check(c != '"' && offset - start < 4096, "Invalid CSV field");
                        offset++;
                    }
                    cells[i] = csv.substring(start, offset);
                }
                if (i + 1 < cells.length) {
                    check(offset < csv.length() && csv.charAt(offset++) == ',', "Missing CSV column");
                }
            }
            if (offset < csv.length()) {
                if (csv.charAt(offset) == '\r') offset++;
                check(offset < csv.length() && csv.charAt(offset++) == '\n', "Invalid CSV row");
            }
            if (first) {
                check(String.join(",", cells).equals(header), "Wrong CSV header");
                first = false;
            } else handler.accept(cells);
        }
        check(!first, "Missing CSV header");
    }
}
