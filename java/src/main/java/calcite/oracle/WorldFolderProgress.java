package calcite.oracle;

// JSON document boundary from pinned MIT Calcite storage/progress.calx and json/gson.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.data.ProgressJson;
import java.io.IOException;
import calcite.world.HistoricalPlayerProgress;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;

final class WorldFolderProgress {
    private WorldFolderProgress() {}

    static final class TextFailure extends IOException {
        private static final long serialVersionUID=1L;
        private final boolean syntax;
        TextFailure(boolean syntax) { super(syntax?"invalid JSON document":"invalid UTF-8");this.syntax=syntax; }
        boolean syntax() { return syntax; }
    }

    static Object decode(byte[] bytes) throws TextFailure {
        var chars=CharBuffer.allocate(bytes.length);
        var decoder=StandardCharsets.UTF_8.newDecoder();
        var status=decoder.decode(ByteBuffer.wrap(bytes),chars,true);
        chars.flip();
        String prefix=chars.toString();
        if(status.isError()) {
            // Only complete buffered chunks precede the decoding problem; a malformed byte past
            // the completed chunk does not supersede a syntax error already encountered there.
            int complete=prefix.length()/8192*8192;
            if(complete!=0) {
                String readable=prefix.substring(0,complete);
                if(readable.stripLeading().startsWith("null")) return null;
                try { JsonReader.parseDocument(readable); }
                catch(IllegalArgumentException wrong) {
                    String details=wrong.getMessage();
                    int at=details.lastIndexOf(" at character ");
                    if(at>=0) try {
                        int position=Integer.parseInt(details.substring(at+14));
                        if(position<complete-1024) throw new TextFailure(true);
                    } catch(NumberFormatException ignored) { /* no independent early offset */ }
                }
            }
            throw new TextFailure(false);
        }
        try { return JsonReader.parseDocument(prefix); }
        catch(IllegalArgumentException malformed) { throw new TextFailure(true); }
    }

    static Integer version(Object value) {
        return HistoricalPlayerProgress.version(value);
    }

    static String encode(Object value,boolean pretty) {
        return ProgressJson.encode(value,pretty);
    }
}
