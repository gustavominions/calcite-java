package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;

/** The saved stock daylight detector's real ticking-column owner. */
final class LiveDaylightDetectors {
    private static final double SIN_SCALE=10430.378350470453;
    private static final StringTag ID=new StringTag("minecraft:daylight_detector");
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final IntSupplier darkness;
    private final DoubleSupplier sunAngle;
    LiveDaylightDetectors(TicketedStockLevel level,LivePlayWorld world,LiveBlockUpdates blocks,
                         IntSupplier darkness,DoubleSupplier sunAngle){
        this.level=Objects.requireNonNull(level);this.world=Objects.requireNonNull(world);this.blocks=Objects.requireNonNull(blocks);
        this.darkness=Objects.requireNonNull(darkness);this.sunAngle=Objects.requireNonNull(sunAngle);
    }
    private static float tableCos(float angle){
        int step=(int)((long)(Math.abs((double)angle)*SIN_SCALE+16384.0+.5)&65535);
        return switch(step){case 0,32768->0f;case 16384->1f;case 49152->-1f;default->(float)StrictMath.sin(step/SIN_SCALE);};
    }
    /** Exact source order, including the quantized cosine and binary32 ease. */
    static int power(int sky,int dark,float sunDegrees,boolean inverted){
        int signal=Math.max(0,sky-dark);
        float angle=sunDegrees*.017453292f;
        if(inverted)signal=15-signal;
        else if(signal>0){
            float target=angle<3.1415927f?0f:6.2831855f;
            angle=angle+(target-angle)*.2f;
            signal=Math.round((float)signal*tableCos(angle));
        }
        return Math.clamp(signal,0,15);
    }
    /** Manual stock switch: first the inverted fact, then a fresh local
     * brightness observation and a second edit only if strength changes. */
    boolean invert(BlockPos pos)throws IOException{
        if(!world.hasSky()||!level.blocksTicking(new ChunkPos(pos.x()>>4,pos.z()>>4)))return false;
        var current=world.state(pos);
        if(current.isEmpty()||!blocks.name(current.getAsInt()).equals(ID.value())
                ||world.blockEntity(pos).filter(row->ID.equals(row.children().get("id"))).isEmpty())return false;
        int s=current.getAsInt();
        boolean inverted=!"true".equals(blocks.prop(s,"inverted"));
        int changed=blocks.with(s,"inverted",Boolean.toString(inverted));
        if(world.replace(pos,changed,2).isEmpty())return false;
        int strength=power(level.light(pos,true),darkness.getAsInt(),(float)sunAngle.getAsDouble(),inverted);
        int next=blocks.with(changed,"power",Integer.toString(strength));
        if(next!=changed)world.replace(pos,next,3);
        return true;
    }
    Turn begin(long gameTime){return world.hasSky()&&gameTime%20==0?new Turn():null;}
    /** A single level's observation shared by its existing row-ordered ticker. */
    final class Turn {
        private boolean sampled;
        private int dark;
        private float angle;
        boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
            if(!ID.equals(row.children().get("id")))return false;
            if(!(row.children().get("x") instanceof IntTag x)
                    ||!(row.children().get("y") instanceof IntTag y)
                    ||!(row.children().get("z") instanceof IntTag z))return true;
            var pos=new BlockPos(x.value(),y.value(),z.value());
            if(!pos.chunk().equals(column)||!level.blocksTicking(new ChunkPos(column.x(),column.z())))return true;
            var state=world.state(pos);
            if(state.isEmpty()||!blocks.name(state.getAsInt()).equals(ID.value()))return true;
            if(!sampled){dark=darkness.getAsInt();angle=(float)sunAngle.getAsDouble();sampled=true;}
            int s=state.getAsInt(),strength=power(level.light(pos,true),dark,angle,"true".equals(blocks.prop(s,"inverted")));
            int next=blocks.with(s,"power",Integer.toString(strength));
            if(next!=s)world.replace(pos,next,3);
            return true;
        }
    }
    void tick(Set<BlockPos.ChunkPos> columns,long gameTime)throws IOException{
        var turn=begin(gameTime);
        if(turn==null)return;
        for(var column:columns){
            var at=new ChunkPos(column.x(),column.z());
            if(!level.blocksTicking(at))continue;
            var full=level.full(at).orElse(null);
            if(full==null||full.document()==null||
                    !(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row)turn.tickRow(column,row);
        }
    }
}
