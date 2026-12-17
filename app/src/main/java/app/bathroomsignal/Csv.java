package app.bathroomsignal;

import java.io.IOException;
import java.io.Writer;

final class Csv {
    static void writeRow(Writer writer, String... fields) throws IOException {
        for (int index = 0; index < fields.length; index++) {
            if (index > 0) writer.write(',');
            String field = fields[index];
            if (field == null) continue;
            if (field.indexOf(',') >= 0 || field.indexOf('"') >= 0
                    || field.indexOf('\n') >= 0 || field.indexOf('\r') >= 0) {
                writer.write('"');
                writer.write(field.replace("\"", "\"\""));
                writer.write('"');
            } else {
                writer.write(field);
            }
        }
        writer.write("\r\n");
    }
}
