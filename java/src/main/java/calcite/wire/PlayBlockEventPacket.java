package calcite.wire;

import calcite.world.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 block_event from an already-accepted world event, not a block update or a request. */
public record PlayBlockEventPacket(BlockPos position,int first,int second,int blockId) {
    private static final int ID=id(CLIENTBOUND,"block_event");
    private static final int MAX_STEPS=4096, MAX_STEP_PACKETS=4096, MAX_TOTAL_PACKETS=65_536;

    public PlayBlockEventPacket {
        Objects.requireNonNull(position);
        if((first & ~255)!=0 || (second & ~255)!=0)throw new IllegalArgumentException("Not a block event byte");
        if(blockId<0)throw new IllegalArgumentException("Negative block event registry ID");
        if(!position.equals(BlockPos.unpack(position.pack())))throw new IllegalArgumentException("Block event position outside wire bounds");
    }

    /** Original Network.heard_packet narrows each already-selected integer argument to its low byte. */
    public static PlayBlockEventPacket fromHeard(BlockPos at,int first,int second,int blockId) {
        return new PlayBlockEventPacket(at,first & 255,second & 255,blockId);
    }

    public byte[] encode()throws ProtocolException{
        return finish(new PacketWriter(16).varInt(ID).i64(position.pack()).u8(first).u8(second).varInt(blockId));
    }

    public static PlayBlockEventPacket decode(byte[] body)throws ProtocolException{
        var r=expect(body,ID);
        var position=BlockPos.unpack(r.i64());
        int first=r.u8(),second=r.u8(),block=r.varInt();
        if(block<0)throw new ProtocolException("Negative block event registry ID");
        r.finish();
        return new PlayBlockEventPacket(position,first,second,block);
    }

    /** Only the heard block/sound subset, in the sequence already observed by the owner. */
    public sealed interface Heard permits Block,Sound {}
    public record Block(PlayBlockEventPacket event) implements Heard { public Block { Objects.requireNonNull(event); } }
    public record Sound(PlaySoundPackets.At event) implements Heard { public Sound { Objects.requireNonNull(event); } }

    /** Count of projected heard effects already pending when the owner produced this drop. */
    public record Drop(int heardBefore,PlayEntityPackets.Spawn spawn) {
        public Drop {
            if(heardBefore<0)throw new IllegalArgumentException("Negative drop heard offset");
            Objects.requireNonNull(spawn);
        }
    }

    /** Products of one event step, already selected by the owner; no audience or world lookup. */
    public record Step(List<Drop> dropSpawns,List<Heard> heard) {
        public Step {
            dropSpawns=List.copyOf(dropSpawns);
            heard=List.copyOf(heard);
        }
    }

    /**
     * Mirrors the pinned drop/heard ordering for these supplied effects only. Start each next step
     * after draining the current one: a second piston's drop must not overtake the first piston.
     * The owner still decides timing, other packet categories and eligibility.
     */
    public static List<byte[]> encodeSteps(List<Step> steps)throws ProtocolException{
        if(steps.size()>MAX_STEPS)throw new ProtocolException("Too many projected block event steps");
        int packetCount=0;
        for(var step:steps){
            if((long)step.dropSpawns().size()+step.heard().size()>MAX_STEP_PACKETS)
                throw new ProtocolException("Too many projected packets in a block event step");
            packetCount+=step.dropSpawns().size()+step.heard().size();
            if(packetCount>MAX_TOTAL_PACKETS)throw new ProtocolException("Projected block event batch exceeds packet cap");
        }
        var out=new ArrayList<byte[]>(packetCount);
        for(var step:steps){
            int heard=0;
            for(var drop:step.dropSpawns()){
                if(drop.heardBefore()>step.heard().size() || drop.heardBefore()<heard)
                    throw new ProtocolException("Block event drops have inconsistent heard offsets");
                while(heard<drop.heardBefore())out.add(encodeHeard(step.heard().get(heard++)));
                out.add(PlayEntityPackets.write(drop.spawn()));
            }
            while(heard<step.heard().size())out.add(encodeHeard(step.heard().get(heard++)));
        }
        return List.copyOf(out);
    }

    private static byte[] encodeHeard(Heard effect)throws ProtocolException{
        return switch(effect){
            case Block b -> b.event().encode();
            case Sound s -> s.event().encode();
        };
    }
}
