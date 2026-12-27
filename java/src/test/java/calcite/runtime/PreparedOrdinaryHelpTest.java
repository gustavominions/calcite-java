package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.ConfigurationPackets;
import calcite.wire.ConfigurationPackets.ChatVisibility;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlayChatPackets;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayJoinBootstrap.EntityEvent;
import calcite.wire.ProtocolException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class PreparedOrdinaryHelpTest {
    // Intentional existing projected ordinary roots, independent of the
    // implementation under test. Native signed aliases stay refused here.
    private static final Set<String> PROJECTED=Set.of("help","list","random","trigger");
    private static boolean projected(String command){return PROJECTED.contains(command.split(" ",2)[0]);}
    private static boolean projectedLine(String line){return line.startsWith("/")&&projected(line.substring(1));}
    public static void main(String[] args)throws Exception {
        for (int permission : List.of(0,1)) {
            var full = route(permission, ChatVisibility.FULL, true);
            var system = route(permission, ChatVisibility.SYSTEM, true);
            var quiet = route(permission, ChatVisibility.FULL, false);
            var hidden = route(permission, ChatVisibility.HIDDEN, true);
            var bare = resource("stock-command-help-779.txt").stream().filter(s->s.startsWith(permission+"\t"))
                    .map(s->s.substring(2)).filter(PreparedOrdinaryHelpTest::projectedLine).toList();
            expect(bare, strings(reply(full,"help")));
            expect(bare, strings(reply(system,"help")));
            expect(List.of(), reply(quiet,"help"));
            expect(List.of(), reply(hidden,"help"));

            var wire = new ArrayList<>(reply(full,"help"));
            wire.addAll(reply(full,"help random"));
            var failure = reply(full,"help bogus");
            wire.addAll(failure);
            wire.addAll(reply(full,"help list uuids"));
            expect(projectedFeedback(),wire.stream().map(HexFormat.of()::formatHex).toList());
            expect(failure.stream().map(HexFormat.of()::formatHex).toList(),
                    reply(quiet,"help bogus").stream().map(HexFormat.of()::formatHex).toList());
            expect(List.of(),reply(hidden,"help bogus"));

            for (String row : resource("stock-command-targeted-help-779.txt")) {
                var cols = row.split("\t",-1);
                if (!cols[0].equals(Integer.toString(permission)) || cols[1].isEmpty()) continue;
                String lookup = fromHex(cols[1]);
                if (lookup.contains("§")) continue; // Detached native help accepts this but player ingress does not.
                var sent = reply(full,"help "+lookup);
                if (cols[2].equals("commands.help.failed")||!projected(lookup)) {
                    expect(failure.stream().map(HexFormat.of()::formatHex).toList(),
                            sent.stream().map(HexFormat.of()::formatHex).toList());
                } else {
                    var lines = new ArrayList<String>();
                    for (int i=3;i<cols.length;i++) lines.add(fromHex(cols[i]));
                    expect(lines, strings(sent));
                }
            }
            rejects(()->reply(full,"list"));
            rejects(()->reply(full,"help "));
            rejects(()->full.receive(PlayChatPackets.writeInbound(new PlayChatPackets.SignedCommand("help",0,0,List.of(),
                    new PlayChatPackets.Seen(0,0,(byte)0))), ignored->{throw new AssertionError("unexpected signed help");}));
            expect("multiplayer.disconnect.illegal_characters",full.receive(command("help me §x"),ignored->{
                throw new AssertionError("illegal chat reached feedback");
            }));
        }
        rejects(()->PreparedOrdinaryHelp.bind(result(ChatVisibility.FULL),7,new EntityEvent(8,(byte)24),
                StockCommandTree.ordinary(0),true));
        rejects(()->PreparedOrdinaryHelp.bind(result(ChatVisibility.FULL),7,new EntityEvent(7,(byte)26),
                StockCommandTree.ordinary(0),true));
        System.out.println("Prepared ordinary help matches the four-root projection of native usage/feedback; omitted signed roots refused");
    }

    private static Result result(ChatVisibility visibility) {
        var cfg = new ConfigurationPackets.ClientInformation("en_us",(byte)2,visibility,true,0,
                ConfigurationPackets.MainHand.RIGHT,false,false,ConfigurationPackets.ParticleStatus.ALL);
        return new Result(new LoginPackets.Profile(new UUID(42,7),"LocalHelp",List.of()),cfg,Optional.empty(),true);
    }

    private static PreparedOrdinaryHelp route(int permission, ChatVisibility visibility, boolean feedback)throws Exception {
        var admitted = result(visibility);
        var route = PreparedOrdinaryHelp.bind(admitted,7,new EntityEvent(7,(byte)(24+permission)),
                StockCommandTree.ordinary(permission),feedback);
        expect(true,route.matches(admitted));
        expect(false,route.matches(result(visibility)));
        return route;
    }

    static byte[] command(String text)throws ProtocolException {
        return PlayChatPackets.writeInbound(new PlayChatPackets.Command(text));
    }

    private static List<byte[]> reply(PreparedOrdinaryHelp route,String text)throws IOException {
        var output = new ArrayList<byte[]>();
        expect(null,route.receive(command(text),output::add));
        return output;
    }

    private static List<String> strings(List<byte[]> packets)throws IOException {
        var lines = new ArrayList<String>();
        for (var packet : packets) {
            var message=PlayChatPresentation.decodeSystem(packet);
            expect(false,message.overlay());
            lines.add(((StringTag)message.content()).value());
        }
        return lines;
    }

    /** Preserve original native witness bytes; select only the already
     * advertised ordinary roots, including native random sub-usages and
     * the unchanged translated failure. */
    static List<String> projectedFeedback()throws IOException{
        var result=new ArrayList<String>();
        for(String hex:resource("ordinary-help-feedback-779.hex")){
            var message=PlayChatPresentation.decodeSystem(HexFormat.of().parseHex(hex));
            if(!(message.content() instanceof StringTag text)||projectedLine(text.value()))result.add(hex);
        }
        return List.copyOf(result);
    }

    static List<String> resource(String name)throws IOException {
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PreparedOrdinaryHelpTest.class.getResourceAsStream("/wire/"+name)),StandardCharsets.UTF_8))){
            return reader.lines().toList();
        }
    }

    private static String fromHex(String s) {
        return new String(HexFormat.of().parseHex(s),StandardCharsets.UTF_8);
    }

    @FunctionalInterface private interface Check { void run()throws IOException; }
    private static void rejects(Check action)throws IOException {
        try { action.run();throw new AssertionError("out-of-scope input accepted"); }
        catch(ProtocolException expected) { }
    }

    private static void expect(Object expected,Object actual) {
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
