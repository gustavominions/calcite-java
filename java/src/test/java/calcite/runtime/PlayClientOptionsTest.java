package calcite.runtime;

import calcite.wire.ConfigurationPackets;
import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.PacketWriter;
import calcite.wire.PlayClientInformationPacket;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayPlayerListPacket;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import static calcite.wire.ConfigurationPackets.ChatVisibility.*;
import static calcite.wire.ConfigurationPackets.MainHand.*;
import static calcite.wire.ConfigurationPackets.ParticleStatus.*;

public final class PlayClientOptionsTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final ChunkPos ORIGIN=new ChunkPos(0,0);
    private static final UUID ID=UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210");
    private static final int ENTITY=301;
    private static final String UNICODE="abcdefghijklmž🧭";
    private static final ClientInformation INITIAL=new ClientInformation("en_us",(byte)12,FULL,true,127,RIGHT,false,true,ALL);
    private static final ClientInformation NEAR=new ClientInformation("en_us",(byte)4,FULL,true,63,LEFT,false,true,ALL);
    private static final ClientInformation COSMETIC=new ClientInformation(UNICODE,(byte)-128,HIDDEN,false,191,LEFT,true,false,MINIMAL);
    private static final ClientInformation REVERT_A=new ClientInformation(UNICODE,(byte)127,HIDDEN,false,255,RIGHT,true,false,MINIMAL);
    private static final ClientInformation REVERT_B=new ClientInformation(UNICODE,(byte)127,HIDDEN,false,191,LEFT,true,false,MINIMAL);
    private static final ClientInformation COSMETIC_ONLY=new ClientInformation("pt_br",(byte)127,HIDDEN,true,191,LEFT,true,true,MINIMAL);
    private static final ClientInformation FORCED=new ClientInformation("en_us",(byte)-4,FULL,true,127,RIGHT,false,true,ALL);
    private static final ClientInformation UNUSUAL=new ClientInformation("pt_br",(byte)-1,HIDDEN,true,255,LEFT,false,true,DECREASED);
    private static final Map<String,ClientInformation> EXPECTED=Map.of(
            "initial",INITIAL,"near",NEAR,"cosmetic",COSMETIC,"revert_a",REVERT_A,"revert_b",REVERT_B,
            "cosmetic_only",COSMETIC_ONLY,"forced",FORCED,"no_profile",NEAR);

    public static void main(String[] args)throws Exception{
        List<String> lines;
        try(var input=PlayClientOptionsTest.class.getResourceAsStream("/calcite/wire/client-information-779.txt")){
            lines=new String(Objects.requireNonNull(input).readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
        var view=fullySent(10);
        var forced=fullySent(16);
        var anonymous=fullySent(10);
        var player=new PlayClientOptions(INITIAL,ENTITY,Optional.of(ID),view,-1);
        var forcedPlayer=new PlayClientOptions(INITIAL,ENTITY,Optional.of(ID),forced,12);
        var noProfile=new PlayClientOptions(INITIAL,ENTITY,Optional.empty(),anonymous,-1);
        Optional<PlayPlayerListPacket.Update> immediate=Optional.empty();
        int requests=0, configurations=0, hats=0, metadata=0, views=0, forget=0, normalizations=0;
        for(int i=0;i<lines.size();i++){
            var row=lines.get(i).split(" ");
            String label=row[1];
            var options=label.startsWith("forced")?forcedPlayer:label.equals("no_profile")?noProfile:player;
            var tracked=label.startsWith("forced")?forced:label.equals("no_profile")?anonymous:view;
            switch(row[0]){
                case "c" -> {
                    byte[] body=HEX.parseHex(row[2]);
                    var info=EXPECTED.get(label);
                    same(ConfigurationPackets.readClientInformation(body),info,"configuration fields");
                    bytes(ConfigurationPackets.writeClientInformation(info),body,"configuration native bytes");
                    var play=PlayClientInformationPacket.write(info);
                    same(Byte.toUnsignedInt(body[0]),0,"configuration opcode");
                    same(Byte.toUnsignedInt(play[0]),14,"Play opcode");
                    bytes(Arrays.copyOfRange(play,1,play.length),Arrays.copyOfRange(body,1,body.length),"common fields");
                    configurations++;
                }
                case "r" -> {
                    byte[] body=HEX.parseHex(row[2]);
                    var info=EXPECTED.get(label);
                    same(PlayClientInformationPacket.read(body),info,"Play fields "+label);
                    bytes(PlayClientInformationPacket.write(info),body,"Play native bytes "+label);
                    var before=tracked.layout();
                    if(label.equals("near"))check(tracked.sent(new ChunkPos(-11,0)),"before shrink old chunk is sent");
                    immediate=options.accept(body);
                    same(tracked.layout(),before,"ingress never mutates current view "+label);
                    same(options.information(),info,"retain all information "+label);
                    requests++;
                }
                case "h" -> {
                    if(row[2].equals("-"))same(immediate,Optional.empty(),"no hat action "+label);
                    else{
                        var packet=immediate.orElseThrow();
                        same(packet.actions(),128,"only UPDATE_HAT");
                        same(packet.entries().getFirst().id(),ID,"subject is the trusted identity");
                        same(packet.entries().getFirst().hat(),label.equals("revert_a"),"hat toggled to requested bit");
                        bytes(PlayPlayerListPacket.writeUpdate(packet),HEX.parseHex(row[2]),"immediate native hat "+label);
                        hats++;
                    }
                    immediate=Optional.empty();
                }
                case "v" -> {
                    same(tracked.layout().orElseThrow().radius(),Integer.valueOf(row[2]),"old view survives until tracking "+label);
                    var delta=options.trackAtTick(ORIGIN,true,10,label.startsWith("forced")?16:0);
                    same(tracked.layout().orElseThrow().radius(),Integer.valueOf(row[3]),"new radius at tracking "+label);
                    same(delta.newForcedRequest(),row[4].equals("-")?OptionalInt.empty():OptionalInt.of(Integer.parseInt(row[4])),"forced log request "+label);
                    same(delta.tracking().newCenter(),Optional.empty(),"same center is never retransmitted");
                    var output=delta.tracking().packets();
                    same(output.size(),Integer.valueOf(row[5]),"one packet per forgotten chunk "+label);
                    same(new HashSet<>(delta.tracking().forgotten()).size(),output.size(),"each chunk forgotten once "+label);
                    for(byte[] packet:output){
                        var next=lines.get(++i).split(" ");
                        same(List.of(next[0],next[1]),List.of("f",label),"native forget label/order");
                        bytes(packet,HEX.parseHex(next[2]),"exact forgotten chunk "+label);
                    }
                    if(label.equals("near")){
                        check(!tracked.sent(new ChunkPos(-11,0)),"after shrink old chunk retired");
                        check(tracked.sent(ORIGIN),"center chunk retained");
                    }
                    forget+=output.size();
                    views++;
                }
                case "m" -> {
                    var payload=options.takeDirtyMetadata();
                    if(row[2].equals("-"))same(payload,Optional.empty(),"no dirty metadata "+label);
                    else{
                        var packet=payload.orElseThrow();
                        same(packet.entity(),ENTITY,"authenticated owner entity ID");
                        byte[] body=HEX.parseHex(row[2]);
                        same(PlayEntityMetadata.read(body),packet,"typed native metadata "+label);
                        bytes(PlayEntityMetadata.write(packet),body,"dirty metadata packet "+label);
                        metadata++;
                    }
                    same(options.takeDirtyMetadata(),Optional.empty(),"dirty fields drain once "+label);
                }
                case "e" -> {
                    byte[] raw=HEX.parseHex(row[2]), canonical=HEX.parseHex(row[3]);
                    same(PlayClientInformationPacket.read(raw),UNUSUAL,"ordinal fallbacks, signed radius and boolean");
                    bytes(PlayClientInformationPacket.write(UNUSUAL),canonical,"canonical native reemission");
                    normalizations++;
                }
                default -> throw new AssertionError(lines.get(i));
            }
        }
        check(requests==7&&configurations==2&&hats==3&&metadata==4&&views==6&&forget==424&&normalizations==1,
                "complete fixture: "+List.of(requests,configurations,hats,metadata,views,forget,normalizations));
        check(UNICODE.length()==16,"supplementary character occupies two language units");
        byte[] valid=PlayClientInformationPacket.write(NEAR);
        for(int n=0;n<valid.length;n++){byte[] piece=Arrays.copyOf(valid,n);reject(()->player.accept(piece));}
        reject(()->player.accept(Arrays.copyOf(valid,valid.length+1)));
        reject(()->player.accept(ConfigurationPackets.writeClientInformation(NEAR)));
        reject(()->ConfigurationPackets.readClientInformation(valid));
        reject(()->player.accept(new PacketWriter().varInt(14).string(UNICODE+"a",17).raw(new byte[8]).toByteArray()));
        reject(()->player.accept(new PacketWriter().varInt(14).varInt(49).raw(new byte[57]).toByteArray()));
        reject(()->player.accept(new byte[]{14,-128,-128,-128,-128,-128,0}));
        same(player.information(),COSMETIC_ONLY,"malformed packet cannot replace a previously accepted snapshot");
        same(player.takeDirtyMetadata(),Optional.empty(),"malformed packet never dirties metadata");
        try{forcedPlayer.trackAtTick(ORIGIN,true,10,33);throw new AssertionError("unsupported far view accepted");}
        catch(IllegalArgumentException outOfScope){same(forced.layout().orElseThrow().radius(),16,"unsupported far view did not mutate old view");}

        System.out.println("Play client options: original signed requests, immediate hat action, 424 delayed chunk forgets, and exact dirty skin/hand slots.");
    }

    private static PlayerChunkView fullySent(int radius)throws Exception{
        var sender=PlayerChunkViewTest.view(PlayerChunkView.Rate.vanilla(),radius);
        int count=0;
        while(count<sender.tracked().size()){
            var batch=sender.next(ORIGIN,false);
            check(!batch.isEmpty(),"prepare fully acknowledged old view");
            count+=PlayerChunkViewTest.chunks(batch).size();
            sender.batchReceived(64f);
        }
        same(count,sender.tracked().size(),"all old chunks delivered before changing options");
        return sender;
    }
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void reject(Checked code)throws Exception{
        try{code.run();throw new AssertionError("malformed client information accepted");}
        catch(ProtocolException expected){/* protocol rejection */}
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static void same(Object actual,Object expected,String label){check(Objects.equals(actual,expected),label+": "+actual+" != "+expected);}
    private static void bytes(byte[] a,byte[] b,String label){check(Arrays.equals(a,b),label+": "+HEX.formatHex(a)+" != "+HEX.formatHex(b));}
}
