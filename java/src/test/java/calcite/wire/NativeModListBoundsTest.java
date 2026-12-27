package calcite.wire;

import java.util.Arrays;
import java.util.HexFormat;
import java.security.MessageDigest;
import calcite.wire.MinecraftProtocol.State;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.MinecraftProtocol.State.CONFIGURATION;
import static calcite.wire.MinecraftProtocol.State.PLAY;

/** Ordinary synthetic module metadata, source-shaped by common.calx::ModListPayload. */
public final class NativeModListBoundsTest {
    private NativeModListBoundsTest(){}
    public static byte[] metadata(int modules,String id,String key,String value){
        var out=new PacketWriter().varInt(modules+1).string(id,256).varInt(1).string(key,64).string(value,128);
        for(int i=0;i<modules;i++){
            out.string("fixture:module_"+i,256).varInt(1).string("fixture:release",64)
                    .string("stable-release-"+i+"."+"0123456789abcdef".repeat(5),128);
        }
        return out.toByteArray();
    }
    public static byte[] packet(State state,byte[] payload){
        return channelPacket(state,"minecraft:mod_list",payload);
    }
    private static byte[] channelPacket(State state,String channel,byte[] payload){
        return new PacketWriter().varInt(PacketRegistry.id(state,SERVERBOUND,"custom_payload"))
                .string(channel,32767).raw(payload).toByteArray();
    }
    @FunctionalInterface private interface Checked{void run()throws ProtocolException;}
    private static void rejected(Checked check)throws Exception{
        try{check.run();throw new AssertionError("out of scope metadata was accepted");}
        catch(ProtocolException expected){}
    }
    private static void hash(byte[] bytes,String expected)throws Exception{
        String actual=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!actual.equals(expected))throw new AssertionError("native fixture SHA-256: "+actual);
    }
    private static void exact(State state,byte[] fields,String payloadHash,String packetHash)throws Exception{
        var packet=packet(state,fields);
        hash(fields,payloadHash);hash(packet,packetHash);
        var decoded=ConfigurationPackets.readVerifiedCustomPayload(state,packet);
        if(!decoded.channel().equals("minecraft:mod_list")||!Arrays.equals(decoded.bytes(),fields))
            throw new AssertionError("typed metadata bytes changed");
        if(ClientDebugDiagnostics.callbackReady(decoded))throw new AssertionError("old raw callback cap changed");
        rejected(()->ConfigurationPackets.readCustomPayload(state,SERVERBOUND,packet));
        rejected(()->LoginConfigurationSession.ModListReceiver.fresh().readPayload(state,packet));
        // Unknown and registered ordinary channels remain under the old raw cap.
        rejected(()->ConfigurationPackets.readVerifiedCustomPayload(state,channelPacket(state,"fixture:other",fields)));
        var stateOwner=new ClientDebugInfo();stateOwner.append(decoded.bytes());
    }
    public static void main(String[] args)throws Exception{
        byte[] play=metadata(430,"test:client","test:build","v1");
        byte[] config=metadata(800,"example:client","example:revision","42");
        if(play.length<=32767||packet(PLAY,play).length>65545||
                config.length<=65545||packet(CONFIGURATION,config).length>128*1024)throw new AssertionError("invalid fixture sizes");
        exact(PLAY,play,"9faffb59784cc57045baa2cd559635268cd9272a0fd8b212dfaa73a89518e5e6",
                "7ec4a556477cb6492a017920fc1bcc56d5f49f6e6ae721443642448bd2b6dc45");
        exact(CONFIGURATION,config,"a0bca7a032c904f59d7ef15c72801a5696579ae9edebf884eba2954cf4a7447c",
                "3acdfe1f7183c1657be327911da72a77f6e5074d0a4671e5b391463646449539");
        rejected(()->ConfigurationPackets.readVerifiedCustomPayload(PLAY,packet(PLAY,config)));
        rejected(()->ConfigurationPackets.readVerifiedCustomPayload(CONFIGURATION,packet(CONFIGURATION,
                metadata(1200,"example:client","example:revision","42"))));
        // Native field-count bound at the existing physical packet ceiling.
        var many=new PacketWriter().varInt(8192);
        for(int i=0;i<8192;i++)many.string("fixture:m"+i,256).varInt(0);
        byte[] max= packet(CONFIGURATION,many.toByteArray());
        if(max.length<=32767||max.length>128*1024)throw new AssertionError("invalid native count fixture");
        hash(max,"04c72e9085fb4dc3aeaa81aa12240c72afccfdd02aa9b3d97fa24c3cd0442f76");
        hash(many.toByteArray(),"2deb921ea728e06272113f675c6ca91e3315a05cf424307a200775f6ad4e95d2");
        var body=ConfigurationPackets.readVerifiedCustomPayload(CONFIGURATION,max);
        if(!Arrays.equals(body.bytes(),many.toByteArray()))throw new AssertionError("native 8192-entry bytes changed");
        byte[] maximum=many.toByteArray(); // 8192's canonical VarInt is two bytes.
        var malformed=new PacketWriter().varInt(8193).raw(Arrays.copyOfRange(maximum,2,maximum.length)).toByteArray();
        rejected(()->ConfigurationPackets.readVerifiedCustomPayload(CONFIGURATION,packet(CONFIGURATION,malformed)));
        var trailing=Arrays.copyOf(play,play.length+1);
        rejected(()->ConfigurationPackets.readVerifiedCustomPayload(PLAY,packet(PLAY,trailing)));
        var truncated=Arrays.copyOf(play,play.length-1);
        rejected(()->ConfigurationPackets.readVerifiedCustomPayload(PLAY,packet(PLAY,truncated)));
        System.out.println("native typed mod_list shape: PLAY "+play.length+" bytes, CONFIG "+config.length+
                " bytes, native 8192-entry bound "+max.length+" wire bytes; unchanged ordinary cap, callback limit, outer bounds and complete shape");
    }
}
