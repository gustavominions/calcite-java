package calcite.wire;

import calcite.world.BlockPos;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static calcite.wire.PlayBlockEventPacket.*;

public final class PlayBlockEventPacketTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final int NOTE=118,CHEST=245,PISTON=149;
    private static final PlayEntityPackets.Spawn SYNTHETIC_DROP=new PlayEntityPackets.Spawn(77,new UUID(0,77),74,
            new PackedVelocity.Vec(2.5,-59.5,3.5),new PackedVelocity.Vec(0,0,0),(byte)0,(byte)0,(byte)0,0);
    private record Captured(List<Drop> drop, List<Heard> heard) {}

    public static void main(String[] args)throws Exception{
        Map<String,PlayBlockEventPacket> expected=Map.of(
                "note",new PlayBlockEventPacket(new BlockPos(4,-60,18),0,0,NOTE),
                "chest_first",new PlayBlockEventPacket(new BlockPos(8,-60,12),1,1,CHEST),
                "chest_second",new PlayBlockEventPacket(new BlockPos(8,-60,12),1,2,CHEST),
                "chest_still_open",new PlayBlockEventPacket(new BlockPos(8,-60,12),1,1,CHEST),
                "chest_last",new PlayBlockEventPacket(new BlockPos(8,-60,12),1,0,CHEST),
                "piston_first",new PlayBlockEventPacket(new BlockPos(0,-60,2),0,3,PISTON),
                "piston_second",new PlayBlockEventPacket(new BlockPos(2,-60,2),0,3,PISTON),
                "wire_extreme",fromHeard(new BlockPos(-33554432,-2048,33554431),-1,256,PISTON));
        Map<String,Captured> steps=new LinkedHashMap<>();
        Map<String,byte[]> nativeEvent=new HashMap<>();
        List<byte[]> capture=new ArrayList<>();
        int events=0,sounds=0,drops=0,negative=0;
        try(var input=PlayBlockEventPacketTest.class.getResourceAsStream("/calcite/wire/block-event-wire-779.txt");
            var lines=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))){
            for(String line;(line=lines.readLine())!=null;){
                var row=line.split(" ");
                if(row[0].equals("n")){
                    check(row[1].equals("blocked_note")&&row[2].equals("0"),"blocked note produced no event");
                    negative++;
                    continue;
                }
                var step=steps.computeIfAbsent(row[1],key->new Captured(new ArrayList<>(),new ArrayList<>()));
                if(row[0].equals("d")){
                    check(row[1].equals("piston_second")&&row[3].equals("minecraft:torch"),"native second piston requested torch drop");
                    step.drop().add(new Drop(Integer.parseInt(row[2]),SYNTHETIC_DROP));
                    capture.add(PlayEntityPackets.write(SYNTHETIC_DROP));
                    drops++;
                    continue;
                }
                var data=HEX.parseHex(row[2]);
                capture.add(data);
                if(row[0].equals("b")){
                    var packet=decode(data);
                    check(packet.equals(expected.get(row[1]))&&Arrays.equals(data,expected.get(row[1]).encode()),"exact original block event "+row[1]);
                    step.heard().add(new Block(packet));
                    nativeEvent.put(row[1],data);
                    events++;
                }else if(row[0].equals("s")){
                    var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(data);
                    check(Arrays.equals(data,sound.encode()),"existing sound codec exact");
                    check(sound.source()==(row[1].equals("note")?PlaySoundPackets.Source.RECORDS:PlaySoundPackets.Source.BLOCKS),"original sound source");
                    if(row[1].equals("note"))check(Float.floatToRawIntBits(sound.pitch())==0x3f3fc887&&sound.volume()==3f,"exact native note pitch/volume");
                    step.heard().add(new Sound(sound));
                    sounds++;
                }else throw new AssertionError(row[0]);
            }
        }
        check(events==8&&sounds==5&&drops==1&&negative==1,"complete original fixture");
        var ordered=encodeSteps(steps.values().stream().map(s->new Step(s.drop(),s.heard())).toList());
        check(ordered.size()==capture.size(),"expected projected total");
        for(int i=0;i<ordered.size();i++)check(Arrays.equals(ordered.get(i),capture.get(i)),"exact projected frame order "+i);

        var syntheticSpawn=PlayEntityPackets.write(SYNTHETIC_DROP);
        check(index(ordered,nativeEvent.get("piston_first"))<index(ordered,syntheticSpawn)
                && index(ordered,syntheticSpawn)<index(ordered,nativeEvent.get("piston_second")),"piston 1 before drop before piston 2");
        var pair=steps.get("note");
        var afterSound=encodeSteps(List.of(new Step(List.of(new Drop(1,SYNTHETIC_DROP)),pair.heard())));
        check(Arrays.equals(afterSound.get(0),capture.getFirst())&&Arrays.equals(afterSound.get(1),syntheticSpawn)
                &&Arrays.equals(afterSound.get(2),nativeEvent.get("note")),"a heard effect captured before the drop is not delayed");
        reject(()->encodeSteps(List.of(new Step(List.of(new Drop(3,SYNTHETIC_DROP)),pair.heard()))),"unbacked heard offset");
        reject(()->encodeSteps(List.of(new Step(List.of(new Drop(2,SYNTHETIC_DROP),new Drop(0,SYNTHETIC_DROP)),pair.heard()))),"decreasing heard offsets");
        byte[] body=nativeEvent.get("note");
        for(int n=0;n<body.length;n++){byte[] part=Arrays.copyOf(body,n);reject(()->decode(part),"truncated block event");}
        reject(()->decode(Arrays.copyOf(body,body.length+1)),"trailing block event data");
        reject(()->decode(new PacketWriter().varInt(8).i64(0).u8(0).u8(0).varInt(-1).toByteArray()),"negative registry ID");
        try{new PlayBlockEventPacket(new BlockPos(0,2048,0),0,0,NOTE);throw new AssertionError("accepted unrepresentable height");}
        catch(IllegalArgumentException expectedBounds){/* distinguished from packed input */}
        System.out.println("Block events: 8 native block events, 5 companion sounds, native drop interleaving and exact unsigned/packed bounds.");
    }

    private static int index(List<byte[]> packets,byte[] bytes){
        for(int i=0;i<packets.size();i++)if(Arrays.equals(packets.get(i),bytes))return i;
        throw new AssertionError("missing projected packet");
    }
    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void reject(Checked action,String label)throws Exception{
        try{action.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("Accepted "+label);
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
