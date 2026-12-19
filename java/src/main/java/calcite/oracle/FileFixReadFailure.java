package calcite.oracle;

import java.util.List;

final class FileFixReadFailure extends RuntimeException {
    private final List<String> lines;

    FileFixReadFailure(String message, List<String> lines) {
        super(message);
        this.lines = List.copyOf(lines);
    }

    List<String> lines() {
        return lines;
    }
}
