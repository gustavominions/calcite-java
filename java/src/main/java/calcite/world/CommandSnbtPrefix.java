package calcite.world;

import calcite.wire.NbtCodec.Tag;
import java.util.Optional;
import java.util.Map;

/** Detached use of the bounded inspection parser; it does not change live NBT budgets. */
public final class CommandSnbtPrefix {
    public record Read(Tag value,int end,String translation,String argument) {}
    private static final Map<String,String> KEYS=Map.ofEntries(
            Map.entry("Non-finite numbers are not allowed","infinity_not_allowed"),
            Map.entry("Expected binary numeral","expected_binary_numeral"),
            Map.entry("Expected decimal numeral","expected_decimal_numeral"),
            Map.entry("Expected hexadecimal numeral","expected_hex_numeral"),
            Map.entry("Underscores are not allowed at the start or end of a numeral","underscore_not_allowed"),
            Map.entry("Leading zeroes are not allowed","leading_zero_not_allowed"),
            Map.entry("Expected a non-negative number","expected_non_negative_number"),
            Map.entry("Empty keys are not allowed","empty_key"),
            Map.entry("Invalid array element type","invalid_array_element_type"),
            Map.entry("Expected a valid unquoted string","expected_unquoted_string"),
            Map.entry("Invalid start of unquoted string","invalid_unquoted_start"),
            Map.entry("Expected a number or boolean","expected_number_or_boolean"),
            Map.entry("Expected a UUID string","expected_string_uuid"),
            Map.entry("Invalid string contents","invalid_string_contents"),
            Map.entry("Invalid character name","invalid_character_name"));
    private CommandSnbtPrefix() {}

    public static String print(Tag value) { return NbtInspection.print(value); }

    public static Optional<Read> read(String text,int start) {
        try {
            var prefix=SnbtInspection.prefix(text,start);
            String why=prefix.diagnostic();
            if (why==null) return Optional.of(new Read(prefix.tag(),prefix.end(),null,null));
            String key=KEYS.get(why);
            if (key!=null) return Optional.of(new Read(null,prefix.end(),"snbt.parser."+key,null));
            if (why.startsWith("Expected literal "))
                return Optional.of(new Read(null,prefix.end(),"argument.literal.incorrect",why.substring(17)));
            if (why.startsWith("No such operation: "))
                return Optional.of(new Read(null,prefix.end(),"snbt.parser.no_such_operation",why.substring(19)));
            if (why.startsWith("Failed to parse number '") && why.endsWith("'"))
                return Optional.of(new Read(null,prefix.end(),"snbt.parser.number_parse_failure",why.substring(24,why.length()-1)));
            if (why.matches("Expected a [248] digit hexadecimal escape"))
                return Optional.of(new Read(null,prefix.end(),"snbt.parser.expected_hex_escape",why.substring(11,12)));
            return Optional.empty();
        } catch (NbtInspection.Error malformed) {
            // The caller must classify this as unsupported; this profile exposes prose diagnostics,
            // not the component translation keys needed by command_parse.
            return Optional.empty();
        }
    }
}
