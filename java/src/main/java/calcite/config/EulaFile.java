package calcite.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** The pinned Calcite eula.txt read/default behavior. Never writes an agreement. */
public final class EulaFile {
    private EulaFile() {}
    public static final String LINK = "https://aka.ms/MinecraftEULA";
    public record Result(boolean agreed, List<String> warnings) {
        public Result { warnings = List.copyOf(warnings); }
    }

    public static Result read(Path path, String date) {
        Objects.requireNonNull(path);
        Objects.requireNonNull(date);
        try {
            var properties = OrderedProperties.parse(Files.readString(path, StandardCharsets.ISO_8859_1));
            String value = properties.get("eula");
            return new Result(value != null && value.toLowerCase(Locale.ROOT).equals("true"), List.of());
        } catch (IOException | IllegalArgumentException unreadable) {
            String warning = "Failed to load " + path;
            try {
                Files.writeString(path, defaultText(date), StandardCharsets.ISO_8859_1);
                return new Result(false, List.of(warning));
            } catch (IOException failedWrite) {
                return new Result(false, List.of(warning, "Failed to save " + path + "\n" + failedWrite));
            }
        }
    }

    public static String defaultText(String date) {
        var properties = new OrderedProperties();
        properties.set("eula", "false");
        return properties.store("By changing the setting below to TRUE you are indicating your agreement to our EULA (" + LINK + ").", date);
    }
}
