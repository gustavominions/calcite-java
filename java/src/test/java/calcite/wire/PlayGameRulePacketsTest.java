package calcite.wire;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import static calcite.wire.PlayGameRulePackets.*;
import static calcite.wire.PlayGameRulePackets.Rule.*;

public final class PlayGameRulePacketsTest {
    private static final int DIFFICULTY=4,LOCK=29,EDIT=58,SHOW=41;
    record Vector(boolean clientbound, byte[] body) {}

    static List<Vector> fixture() throws ProtocolException {
        var data=new ArrayList<Vector>();
        data.add(new Vector(true,screen(false).encode()));
        data.add(new Vector(true,screen(true).encode()));
        data.add(new Vector(true,new Values(List.of(val(KEEP_INVENTORY,"true"))).encode()));
        data.add(new Vector(true,new Values(List.of()).encode()));
        for(var difficulty:PlayJoinPackets.Difficulty.values()){
            data.add(new Vector(false,new ChangeDifficulty(difficulty).encode()));
            data.add(new Vector(true,PlayJoinPackets.writeDifficulty(new PlayJoinPackets.DifficultyChange(difficulty,(difficulty.ordinal()&1)!=0))));
        }
        data.add(new Vector(false,new LockDifficulty(false).encode()));
        data.add(new Vector(false,new LockDifficulty(true).encode()));
        data.add(new Vector(false,new EditRules(List.of()).encode()));
        data.add(new Vector(false,new EditRules(List.of(new Edit(RANDOM_TICK_SPEED,"17"),
                new Edit(KEEP_INVENTORY,"\"true\""),new Edit(KEEP_INVENTORY,"false"),
                new Edit(FIRE_SPREAD_RADIUS_AROUND_PLAYER,"-1"),new Edit(ADVANCE_TIME,"x".repeat(62)+"👋"))).encode()));
        var full=new ArrayList<Edit>();
        for(int i=0;i<MAX_EDITS;i++)full.add(new Edit(Rule.values()[i%Rule.values().length],Integer.toString(i)));
        data.add(new Vector(false,new EditRules(full).encode()));
        return List.copyOf(data);
    }

    public static void main(String[] args)throws Exception{
        var supplied=fixture();
        if(args.length==2&&args[0].equals("--emit")){
            try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[1])))){
                for(var v:supplied){out.writeBoolean(v.clientbound());out.writeInt(v.body().length);out.write(v.body());}
            }
            return;
        }
        List<byte[]> nativeBodies;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayGameRulePacketsTest.class
                .getResourceAsStream("/wire/game-rules-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size()==17&&supplied.size()==17,"both directions of screen fixtures");
        for(int i=0;i<supplied.size();i++){
            var v=supplied.get(i);var data=nativeBodies.get(i);
            exact(data,v.body(),"native screen packet "+i);
            exact(data,decode(v.clientbound(),data),"round trip "+i);
            // Both complete maps plus the edit maximum are also checked at their late boundary.
            for(int k=0;k<Math.min(64,data.length);k++){
                var prefix=Arrays.copyOf(data,k);
                denied(()->decode(v.clientbound(),prefix));
            }
            denied(()->decode(v.clientbound(),Arrays.copyOf(data,data.length-1)));
            denied(()->decode(v.clientbound(),Arrays.copyOf(data,data.length+1)));
        }
        check(decodeValues(nativeBodies.get(0)).rules().size()==58&&decodeValues(nativeBodies.get(1)).rules().size()==59,
                "feature-gated minecart rule is actually absent or present");
        var edit=(EditRules)decodeRequest(nativeBodies.get(15));
        check(edit.edits().get(1).rule()==KEEP_INVENTORY&&edit.edits().get(2).rule()==KEEP_INVENTORY
                && edit.edits().get(1).value().equals("\"true\"")&&edit.edits().get(4).value().length()==64,
                "ordered duplicate, quoted value, max UTF-16 length");
        check(((EditRules)decodeRequest(nativeBodies.getLast())).edits().size()==256,"max edits accepted");
        denied(()->decodeRequest(new PacketWriter().varInt(EDIT).varInt(257).toByteArray()));
        denied(()->decodeRequest(new PacketWriter().varInt(EDIT).varInt(1).varInt(-1).u8(0).toByteArray()));
        denied(()->decodeRequest(new PacketWriter().varInt(EDIT).varInt(1).varInt(Rule.values().length).u8(0).toByteArray()));
        denied(()->decodeRequest(new PacketWriter().varInt(EDIT).varInt(1).varInt(0).string("x".repeat(63)+"👋",65).toByteArray()));
        denied(()->decodeValues(new PacketWriter().varInt(SHOW).varInt(2).string("advance_time",64).string("true",64)
                .string("minecraft:advance_time",64).string("false",64).toByteArray()));
        denied(()->decodeValues(new PacketWriter().varInt(SHOW).varInt(1).string("minecraft:Bad",64).string("true",64).toByteArray()));
        check(decodeRequest(new PacketWriter().varInt(DIFFICULTY).varInt(-1).toByteArray())
                .equals(new ChangeDifficulty(PlayJoinPackets.Difficulty.HARD)),"vanilla wraps invalid difficulty ID");
        check(decodeRequest(new byte[]{LOCK,1}).equals(new LockDifficulty(true)),"lock opcode");
        System.out.println("Rule screen: 17 exact original packets, 59 stock registry IDs, gated snapshots, max 256 ordered raw edits and difficulty requests");
    }

    private static Values screen(boolean experiment){
        var out=new ArrayList<RuleValue>();
        for(var rule:Rule.values()){
            if(rule==MAX_MINECART_SPEED&&!experiment)continue;
            String value=switch(rule){
                case FIRE_SPREAD_RADIUS_AROUND_PLAYER -> experiment?"-1":"128";
                case KEEP_INVENTORY -> experiment?"true":"false";
                case MAX_MINECART_SPEED -> "1000";
                case RANDOM_TICK_SPEED -> experiment?"17":"3";
                case MAX_BLOCK_MODIFICATIONS -> "32768";
                case MAX_COMMAND_FORKS,MAX_COMMAND_SEQUENCE_LENGTH -> "65536";
                case MAX_ENTITY_CRAMMING -> "24";
                case MAX_SNOW_ACCUMULATION_HEIGHT -> "1";
                case PLAYERS_NETHER_PORTAL_CREATIVE_DELAY -> "0";
                case PLAYERS_NETHER_PORTAL_DEFAULT_DELAY -> "80";
                case PLAYERS_SLEEPING_PERCENTAGE -> "100";
                case RESPAWN_RADIUS -> "10";
                case IMMEDIATE_RESPAWN,LAVA_SOURCE_CONVERSION,LIMITED_CRAFTING,REDUCED_DEBUG_INFO,TNT_EXPLOSION_DROP_DECAY,UNIVERSAL_ANGER -> "false";
                default -> "true";
            };
            out.add(val(rule,value));
        }
        return new Values(out);
    }
    private static RuleValue val(Rule r,String value){return new RuleValue(r.key(),value);}
    private static byte[] decode(boolean client,byte[] body)throws ProtocolException {
        if(!client)return decodeRequest(body).encode();
        if(body.length>0&&(body[0]&255)==11)return PlayJoinPackets.writeDifficulty(PlayJoinPackets.readDifficulty(body));
        return decodeValues(body).encode();
    }
    private static void exact(byte[] a,byte[] b,String why){
        if(!Arrays.equals(a,b))throw new AssertionError(why+": "+HexFormat.of().formatHex(a)+" != "+HexFormat.of().formatHex(b));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    @FunctionalInterface private interface Checked {void run()throws IOException;}
    private static void denied(Checked f)throws IOException{
        try{f.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("malformed rule screen packet accepted");
    }
}
