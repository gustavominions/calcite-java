package calcite.plugin;

import calcite.wire.NbtCodec;
import calcite.wire.PlayChatPackets;
import java.io.IOException;
import java.util.*;

/** Staged player-chat event fields. The signed message is immutable. */
public final class CalciteV1Chat {
    private CalciteV1Chat(){}
    public record Decision(boolean cancelled,PlayChatPackets.Mask filter,boolean forceFilter,Set<Long> excluded) {
        public Decision { Objects.requireNonNull(filter);excluded=Set.copyOf(excluded); }
    }

    static final class Stage implements CalciteV1Core.EventState {
        private final long player;
        private final String message;
        private final boolean writable;
        private boolean cancelled,force;
        private PlayChatPackets.Mask filter;
        private Set<Long> excluded;
        private byte[] input;
        Stage(long player,String message,Decision initial,boolean writable) {
            this.player=player;this.message=message;this.writable=writable;
            cancelled=initial.cancelled();force=initial.forceFilter();filter=initial.filter();excluded=initial.excluded();
            refresh();
        }
        private void refresh() {
            var fields=new LinkedHashMap<String,NbtCodec.Tag>();
            fields.put("player",new NbtCodec.LongTag(player));fields.put("message",new NbtCodec.StringTag(message));
            var mask=encodeMask(filter);
            if(mask!=null)fields.put("filter_mask",mask);
            if(!excluded.isEmpty())fields.put("excluded_recipients",new NbtCodec.ListTag(4,
                    excluded.stream().<NbtCodec.Tag>map(NbtCodec.LongTag::new).toList()));
            try{input=NbtCodec.writeNetwork(new NbtCodec.CompoundTag(fields));}
            catch(IOException invalid){throw new IllegalArgumentException("invalid chat event",invalid);}
        }
        @Override public int eventId(){return 10;}
        @Override public byte[] input(){return input;}
        @Override public int cancelled(){return cancelled?1:0;}
        @Override public boolean canCancel() { return writable; }
        @Override public boolean hasMutableField() { return writable; }
        @Override public int cancel(boolean value){if(!canCancel())return -10;cancelled=value;return CalciteV1.OK;}
        Decision decision(){return new Decision(cancelled,filter,force,excluded);}
        @Override public int set(String name,byte[] memory,long ptr,long length) {
            if(name.equals("player")||name.equals("message"))return -10;
            if(!name.equals("filter_mask")&&!name.equals("excluded_recipients"))return -9;
            if(!writable)return -10;
            if(length<1||length>65536)return -11;
            try{
                var tag=NbtCodec.readNetwork(Arrays.copyOfRange(memory,(int)ptr,(int)(ptr+length)));
                if(name.equals("filter_mask")){
                    var next=decodeMask(tag,message.length());
                    if(next==null)return -11;
                    filter=next;force=true;
                }else{
                    if(!(tag instanceof NbtCodec.ListTag list)||list.elements().size()>128)return -11;
                    var next=new LinkedHashSet<Long>();
                    for(var item:list.elements()){
                        if(!(item instanceof NbtCodec.LongTag v)||!new CalciteV1.Handle(v.value()).isKind(1))return -11;
                        next.add(v.value());
                    }
                    excluded=Set.copyOf(next);
                }
                refresh();return CalciteV1.OK;
            }catch(IOException|IllegalArgumentException invalid){return -11;}
        }
    }

    private static NbtCodec.Tag encodeMask(PlayChatPackets.Mask mask) {
        if(mask instanceof PlayChatPackets.Pass)return null;
        if(mask instanceof PlayChatPackets.FullyFiltered)
            return new NbtCodec.CompoundTag(Map.of("type",new NbtCodec.StringTag("fully_filtered")));
        byte[] bytes=((PlayChatPackets.Partial)mask).mask();
        long[] words=new long[(bytes.length+7)/8];
        for(int i=0;i<bytes.length;i++)words[i/8]|=(long)(bytes[i]&255)<<(8*(i%8));
        var fields=new LinkedHashMap<String,NbtCodec.Tag>();
        fields.put("type",new NbtCodec.StringTag("partially_filtered"));fields.put("mask",new NbtCodec.LongArrayTag(words));
        return new NbtCodec.CompoundTag(fields);
    }
    private static PlayChatPackets.Mask decodeMask(NbtCodec.Tag tag,int units) {
        if(!(tag instanceof NbtCodec.CompoundTag compound)||
                !(compound.children().get("type") instanceof NbtCodec.StringTag type))return null;
        if(type.value().equals("pass_through"))return new PlayChatPackets.Pass();
        if(type.value().equals("fully_filtered"))return new PlayChatPackets.FullyFiltered();
        if(!type.value().equals("partially_filtered")||
                !(compound.children().get("mask") instanceof NbtCodec.LongArrayTag mask))return null;
        long[] words=mask.value();
        if(words.length>(units+63)/64)return null;
        if(words.length>0&&units%64!=0&&words.length==(units+63)/64
                &&(words[words.length-1]>>>(units%64))!=0)return null;
        byte[] bytes=new byte[words.length*8];
        for(int i=0;i<bytes.length;i++)bytes[i]=(byte)(words[i/8]>>>(8*(i%8)));
        int size=bytes.length;while(size>0&&bytes[size-1]==0)size--;
        return new PlayChatPackets.Partial(Arrays.copyOf(bytes,size));
    }
}
