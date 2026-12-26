package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkDistanceManager;
import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import java.util.function.*;
import java.util.random.RandomGenerator;

/** Preserves precisely the legacy natural RNG calls in diagnostic replay. The draw receipts
 * are entropy inputs, unlike ALLOCATION, which only validates IDs made by the actual owner. */
final class StockNaturalAudit {
    enum Route { THUNDER_LEGACY,LEVEL_SHUFFLE,LEGACY_SPAWNS }
    record Site(String type,BlockPos position,long holder,long epoch){
        byte[] key(){return new PacketWriter().string(type,256).i32(position.x()).i32(position.y()).i32(position.z())
                .varLong(holder).varLong(epoch).toByteArray();}
    }
    private final ReplayInputTape tape;private final String dimension;
    private final Function<ChunkPos,ChunkDistanceManager.Demand> holders;
    private long time;private int ordinal;private boolean active;
    StockNaturalAudit(ReplayInputTape tape,String dimension,Function<ChunkPos,ChunkDistanceManager.Demand> holders){
        this.tape=tape;this.dimension=dimension;this.holders=holders;
    }
    void begin(long time,Route route,int tracked,int difficulty,List<ChunkPos> order,Set<ChunkPos> listed,Set<ChunkPos> activeColumns){
        if(active||tracked<0||difficulty<0||difficulty>3||order.size()>131072)
            throw new IllegalStateException("invalid/nested stock natural audit");
        active=true;this.time=time;ordinal=0;
        var w=new PacketWriter().u8(route.ordinal()).varInt(tracked).u8(difficulty).varInt(order.size());
        for(var at:order)w.i32(at.x()).i32(at.z()).u8((listed.contains(at)?1:0)|(activeColumns.contains(at)?2:0));
        verify(StockNaturalReceipt.Kind.BEGIN,w.toByteArray(),new byte[0]);
    }
    void end(){
        verify(StockNaturalReceipt.Kind.END,new byte[0],new byte[0]);active=false;
    }
    Site site(String name,BlockPos at){
        var holder=holders.apply(new ChunkPos(at.x()>>4,at.z()>>4));
        return new Site(name,at,holder.holderSerial(),holder.epoch());
    }
    UUID uuid(Site site,Supplier<UUID> source){
        return read(input(StockNaturalReceipt.Kind.UUID,site.key(),()->new PacketWriter().uuid(source.get()).toByteArray()),
                r->{var uuid=r.uuid();if(uuid.version()!=4||uuid.variant()!=2)throw new ProtocolException("invalid stock UUID entropy");return uuid;});
    }
    void allocation(Site site,int entity,UUID uuid,OptionalLong seed){
        var w=new PacketWriter().varInt(entity).uuid(uuid).bool(seed.isPresent());if(seed.isPresent())w.i64(seed.orElseThrow());
        verify(StockNaturalReceipt.Kind.ALLOCATION,site.key(),w.toByteArray());
    }
    boolean halloween(Site site,BooleanSupplier source){
        return read(input(StockNaturalReceipt.Kind.CALENDAR,site.key(),()->new PacketWriter().bool(source.getAsBoolean()).toByteArray()),
                r->{int b=r.u8();if(b>1)throw new ProtocolException("invalid stock calendar input");return b==1;});
    }
    RandomGenerator legacy(RandomGenerator real){
        return new RandomGenerator(){
            @Override public long nextLong(){throw new IllegalStateException("unsupported legacy natural RNG draw");}
            @Override public int nextInt(int bound){
                if(bound<=0)throw new IllegalArgumentException("invalid natural RNG bound");
                return read(input(StockNaturalReceipt.Kind.INT,new PacketWriter().varInt(bound).toByteArray(),
                        ()->new PacketWriter().varInt(real.nextInt(bound)).toByteArray()),
                        r->{int x=r.varInt();if(x<0||x>=bound)throw new ProtocolException("invalid natural RNG bound result");return x;});
            }
            @Override public float nextFloat(){
                return read(input(StockNaturalReceipt.Kind.FLOAT,new byte[0],()->new PacketWriter().f32(real.nextFloat()).toByteArray()),
                        r->{float x=r.f32();if(!Float.isFinite(x)||x<0||x>=1)throw new ProtocolException("invalid natural float draw");return x;});
            }
            @Override public double nextDouble(){
                return read(input(StockNaturalReceipt.Kind.DOUBLE,new byte[0],()->new PacketWriter().f64(real.nextDouble()).toByteArray()),
                        r->{double x=r.f64();if(!Double.isFinite(x)||x<0||x>=1)throw new ProtocolException("invalid natural double draw");return x;});
            }
        };
    }
    private byte[] input(StockNaturalReceipt.Kind kind,byte[] key,Supplier<byte[]> live){
        if(!active)throw new IllegalStateException("natural input outside owner phase");
        boolean record=tape.mode()==ReplayInputTape.Mode.RECORD;
        var receipt=new StockNaturalReceipt(dimension,time,ordinal=Math.incrementExact(ordinal),kind,key,record?live.get():new byte[0]);
        try{return tape.stockNatural(receipt);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private void verify(StockNaturalReceipt.Kind kind,byte[] key,byte[] actual){
        if(!Arrays.equals(actual,input(kind,key,()->actual)))throw new IllegalStateException("different actual natural owner receipt "+kind);
    }
    @FunctionalInterface private interface Parse<T>{T parse(PacketReader reader)throws ProtocolException;}
    private static <T> T read(byte[] bytes,Parse<T> parse){
        try{var r=new PacketReader(bytes);T value=parse.parse(r);r.finish();return value;}
        catch(ProtocolException failure){throw new UncheckedIOException(failure);}
    }
}
