package calcite.wire;

import calcite.world.BlockPos;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PlayJoinPackets.GameMode.*;
import static calcite.wire.PlayRespawnPackets.*;

public final class PlayRespawnPacketsTest {
    private static final PlayJoinPackets.SpawnInfo DEATH=new PlayJoinPackets.SpawnInfo(0,"minecraft:overworld",SURVIVAL,
            Optional.empty(),false,Optional.of(new PlayJoinPackets.GlobalPos("minecraft:the_nether",new BlockPos(-30_000_000,-63,29_999_999))),0,63);
    private static final PlayJoinPackets.SpawnInfo CREDITS=new PlayJoinPackets.SpawnInfo(0,"minecraft:overworld",SPECTATOR,
            Optional.of(ADVENTURE),true,Optional.empty(),17,63);
    private static final PlayJoinPackets.SpawnInfo TRAVEL=new PlayJoinPackets.SpawnInfo(3,"fixture:deep",CREATIVE,
            Optional.of(SURVIVAL),true,Optional.of(new PlayJoinPackets.GlobalPos("minecraft:the_end",new BlockPos(-16,2047,47))),301,-128);
    private static final PlayJoinPackets.SpawnInfo MASK=new PlayJoinPackets.SpawnInfo(3,"minecraft:the_nether",ADVENTURE,
            Optional.of(SPECTATOR),false,Optional.empty(),0,32);

    static final int CLIENTBOUND_COUNT=10, COMMAND_COUNT=3;
    public static List<byte[]> fixture() throws ProtocolException {
        var out=new ArrayList<byte[]>(CLIENTBOUND_COUNT+COMMAND_COUNT);
        out.add(writeRespawn(Respawn.afterDeath(DEATH)));
        out.add(writeRespawn(Respawn.afterCredits(CREDITS)));
        out.add(writeRespawn(Respawn.changeDimension(TRAVEL)));
        out.add(writeRespawn(new Respawn(MASK,0x82)));
        out.add(writeHealth(new Health(20,20,5)));
        out.add(writeHealth(new Health(0,2,0)));
        out.add(writeHealth(new Health(1.25f,130,.375f)));
        out.add(writeExperience(new Experience(0,0,0)));
        out.add(writeExperience(new Experience(.6875f,260,90001)));
        out.add(writeExperience(new Experience(.125f,16384,2097152)));
        for(ClientCommand c:ClientCommand.values())out.add(writeClientCommand(c));
        return List.copyOf(out);
    }

    static List<byte[]> invalidCommands() {
        return List.of(rawCommand(-1),rawCommand(3),rawCommand(Integer.MAX_VALUE));
    }
    private static int id(PacketRegistry.Direction dir,String name) { return PacketRegistry.id(PLAY,dir,name); }
    private static byte[] rawCommand(int action) {
        return new PacketWriter().varInt(id(SERVERBOUND,"client_command")).varInt(action).toByteArray();
    }

    public static void main(String[] args) throws Exception {
        List<byte[]> nativeBodies;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayRespawnPacketsTest.class
                .getResourceAsStream("/wire/respawn-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=r.lines().map(HexFormat.of()::parseHex).toList();
        }
        var java=fixture();
        eq(nativeBodies.size(),CLIENTBOUND_COUNT+COMMAND_COUNT);
        eq(java.size(),nativeBodies.size());
        for(int i=0;i<java.size();i++){
            var actual=java.get(i);var expected=nativeBodies.get(i);int at=i;
            bytes(actual,expected,"native encoding of "+i);
            bytes(reencode(at,expected),expected,"Java decode then encode "+i);
            for(int n=0;n<actual.length;n++){
                var shortBody=Arrays.copyOf(actual,n);
                denied(()->reencode(at,shortBody));
            }
            denied(()->reencode(at,Arrays.copyOf(actual,actual.length+1)));
        }
        var killed=readRespawn(java.getFirst());
        check(killed.spawn().equals(DEATH)&&!killed.keepsEntityData()&&!killed.keepsAttributeModifiers(),"death keeps neither client bit");
        var credits=readRespawn(java.get(1));
        check(credits.spawn().equals(CREDITS)&&!credits.keepsEntityData()&&credits.keepsAttributeModifiers(),"End credits only keep modifiers");
        var travel=readRespawn(java.get(2));
        check(travel.spawn().equals(TRAVEL)&&travel.keepsEntityData()&&travel.keepsAttributeModifiers(),"dimension travel keeps both client bits");
        var raw=readRespawn(java.get(3));
        check(raw.dataToKeep()==0x82&&raw.keepsEntityData()&&!raw.keepsAttributeModifiers(),"keeps opaque higher flags separate");
        eq(readExperience(java.get(8)),new Experience(.6875f,260,90001));
        eq(readHealth(java.get(6)),new Health(1.25f,130,.375f));
        for(var command:ClientCommand.values())eq(readClientCommand(java.get(10+command.ordinal())),command);
        for(var action:List.of(-1,3,Integer.MAX_VALUE)){
            var problem=denied(()->readClientCommand(rawCommand(action)));
            eq(problem.getMessage(),"Failed to decode packet 'serverbound/minecraft:client_command': Index "+action+" out of bounds for length 3");
        }
        denied(()->readClientCommand(writeRespawn(killed))); // State/direction dispatch must use the right packet.
        negativeDimension();
        var weird=writeHealth(new Health(Float.intBitsToFloat(0x7fa12345),0,-0.0f));
        bytes(writeHealth(readHealth(weird)),weird,"codec preserves float bits; the gameplay owner supplies valid state");
        System.out.println("Respawn wire: "+CLIENTBOUND_COUNT+" exact native clientbound bodies, "+COMMAND_COUNT
                +" serverbound commands, movement-independent keep flags and vitals");
    }

    private static void negativeDimension() throws Exception {
        var invalid=new PlayJoinPackets.SpawnInfo(-1,DEATH.dimension(),DEATH.mode(),DEATH.previousMode(),
                DEATH.flat(),DEATH.lastDeath(),DEATH.portalCooldown(),DEATH.seaLevel());
        denied(()->writeRespawn(Respawn.afterDeath(invalid)));
        var packet=new PacketWriter().varInt(id(CLIENTBOUND,"respawn"));
        PlayJoinPackets.writeSpawnInfo(packet,invalid);
        denied(()->readRespawn(packet.u8(0).toByteArray()));
        var badId=new PacketWriter().varInt(id(CLIENTBOUND,"respawn")).varInt(0).string("Invalid Namespace:bad",32767);
        denied(()->readRespawn(badId.toByteArray()));
    }
    private static byte[] reencode(int at,byte[] b) throws ProtocolException {
        if(at<4)return writeRespawn(readRespawn(b));
        if(at<7)return writeHealth(readHealth(b));
        if(at<10)return writeExperience(readExperience(b));
        return writeClientCommand(readClientCommand(b));
    }
    @FunctionalInterface private interface Action { void run() throws Exception; }
    private static ProtocolException denied(Action op)throws Exception{
        try{op.run();}catch(ProtocolException expected){return expected;}
        throw new AssertionError("unexpected acceptance of malformed packet");
    }
    private static void bytes(byte[] a,byte[] b,String context){
        check(Arrays.equals(a,b),context+": "+HexFormat.of().formatHex(a)+" vs "+HexFormat.of().formatHex(b));
    }
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static void check(boolean yes,String context){if(!yes)throw new AssertionError(context);}
}
