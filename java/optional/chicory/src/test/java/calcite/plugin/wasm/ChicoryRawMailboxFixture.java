package calcite.plugin.wasm;
import calcite.plugin.RawGuestMailboxFixture;
import java.nio.file.*;
import java.util.HexFormat;

public final class ChicoryRawMailboxFixture {
    private static byte[] fixture(String name)throws Exception{return HexFormat.of().parseHex(Files.readString(Path.of("fixtures",name+".hex")).replaceAll("\\s",""));}
    public static void main(String[] args)throws Exception{
        RawGuestMailboxFixture.run(ChicoryEndpoint.module("sender",fixture("raw-mail-sender")),
                ChicoryEndpoint.rawTimedModule("receiver",fixture("raw-mail-receiver")));
    }
}
