package calcite.data;

/** Java string escaping used by native identifier diagnostics. */
public final class JavaEscapes {
    private JavaEscapes() {}

    public static String escape(String value) {
        var out = new StringBuilder();
        String hex = "0123456789ABCDEF";
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 32 || c > 127) {
                        out.append("\\u");
                        for (int j = 12; j >= 0; j -= 4) out.append(hex.charAt((c >> j) & 15));
                    } else out.append(c);
                }
            }
        }
        return out.toString();
    }
}
