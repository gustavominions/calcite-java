package calcite.config;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class EulaFileTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("calcite-eula-test"), file = dir.resolve("eula.txt");
        try {
            final String date = "Thu Oct 29 10:48:03 CET 2026";
            var missing = EulaFile.read(file, date);
            assert !missing.agreed() && missing.warnings().equals(java.util.List.of("Failed to load " + file));
            String original = "#By changing the setting below to TRUE you are indicating your agreement to our EULA (https://aka.ms/MinecraftEULA).\n"
                    + "#" + date + "\neula=false\n";
            assert Files.readString(file).equals(original);
            assert EulaFile.read(file, date).warnings().isEmpty();
            Files.writeString(file, "eula=true \n", StandardCharsets.ISO_8859_1);
            assert !EulaFile.read(file, date).agreed();
            assert Files.readString(file).equals("eula=true \n");
            // Explicit synthetic owner agreement fixture, never a real installation or account.
            Files.writeString(file, "#é\neula=TrUe\n", StandardCharsets.ISO_8859_1);
            assert EulaFile.read(file, date).agreed();
            Files.writeString(file, "eula=\\u1\n");
            assert !EulaFile.read(file, date).agreed() && Files.readString(file).equals(original);
            Files.delete(file);
            var blocked = EulaFile.read(file.resolve("nested"), date);
            assert !blocked.agreed() && blocked.warnings().size() == 2;
        } finally {
            Files.deleteIfExists(file);
            Files.delete(dir);
        }
    }
}
