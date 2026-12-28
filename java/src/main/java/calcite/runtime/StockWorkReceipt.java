package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.ProtocolException;
import calcite.world.ChunkPos;
import java.util.*;

/** Owner inputs and observations for one advancement of the stock ticket work queue.
 * The log cannot create demands or provide chunk data. */
public record StockWorkReceipt(String dimension,Cut cut) {
    public static final int TAG=250;
    private static final int MAX_POSITIONS=131072;
    public enum Stage { POLL_FULL, START_FULL, START_BORDER, POLL_BORDER }
    public enum JobKind { FULL, BORDER, READ_HALO, STARTS, FULL_STAGED, PUBLISH_FULL, FULL_PREPARED, PUBLISH_RESUME, PUBLISH_PROMOTE }
    public sealed interface Cut permits Begin,Attempt,Job,Result,Capacity,End {}
    public record Begin(int budget,List<ChunkPos> demand) implements Cut {
        public Begin {if(budget<0)throw new IllegalArgumentException("negative work budget");demand=positions(demand);}
    }
    public record Attempt(Stage stage,ChunkPos position,long holder,long epoch) implements Cut {
        public Attempt {Objects.requireNonNull(stage);identity(position,holder,epoch);}
    }
    public record Job(JobKind kind,ChunkPos position,long holder,long epoch) implements Cut {
        public Job {Objects.requireNonNull(kind);identity(position,holder,epoch);}
    }
    public record Result(Stage stage,ChunkPos position,boolean started,boolean ready,boolean failed) implements Cut {
        public Result {
            Objects.requireNonNull(stage);Objects.requireNonNull(position);
            if((ready&&stage!=Stage.POLL_FULL)||(failed&&started))throw new IllegalArgumentException("impossible work result");
        }
    }
    public record Capacity(int limit,int inFlight,int slots) implements Cut {
        public Capacity {if(limit<1||inFlight<0||slots<0||slots>Math.max(0,limit-inFlight))
            throw new IllegalArgumentException("invalid work capacity");}
    }
    public record End(List<ChunkPos> full) implements Cut {
        public End {full=positions(full);}
    }
    public StockWorkReceipt {
        Objects.requireNonNull(cut);
        if(dimension==null||dimension.length()>256||!dimension.matches("[a-z0-9_.-]+:[a-z0-9/._-]+"))
            throw new IllegalArgumentException("invalid work receipt dimension");
    }
    private static void identity(ChunkPos at,long holder,long epoch){
        Objects.requireNonNull(at);if(holder<=0||epoch<=0)throw new IllegalArgumentException("invalid work demand identity");
    }
    private static List<ChunkPos> positions(List<ChunkPos> list){
        var copy=List.copyOf(list);
        if(copy.size()>MAX_POSITIONS||new HashSet<>(copy).size()!=copy.size())
            throw new IllegalArgumentException("invalid work position list");
        return copy;
    }
    byte[] encode(){
        var w=new PacketWriter().string(dimension,256);
        switch(cut){
            case Begin b->{w.u8(0).varInt(b.budget());write(w,b.demand());}
            case Attempt a->{w.u8(1).u8(a.stage().ordinal());write(w,a.position());w.varLong(a.holder()).varLong(a.epoch());}
            case Job j->{w.u8(2).u8(j.kind().ordinal());write(w,j.position());w.varLong(j.holder()).varLong(j.epoch());}
            case Result r->{w.u8(3).u8(r.stage().ordinal());write(w,r.position());w.u8((r.started()?1:0)|(r.ready()?2:0)|(r.failed()?4:0));}
            case Capacity c->w.u8(4).varInt(c.limit()).varInt(c.inFlight()).varInt(c.slots());
            case End e->{w.u8(5);write(w,e.full());}
        }
        return w.toByteArray();
    }
    public static StockWorkReceipt decode(byte[] bytes)throws ProtocolException{
        var r=new PacketReader(bytes);String dim=r.string(256);int tag=r.u8();
        try{
            Cut cut=switch(tag){
                case 0->new Begin(r.varInt(),readList(r));
                case 1->new Attempt(readEnum(r,Stage.values()),read(r),r.varLong(),r.varLong());
                case 2->new Job(readEnum(r,JobKind.values()),read(r),r.varLong(),r.varLong());
                case 3->{
                    var stage=readEnum(r,Stage.values());var at=read(r);int bit=r.u8();
                    if(bit>7)throw new ProtocolException("invalid stock work result bits");
                    yield new Result(stage,at,(bit&1)!=0,(bit&2)!=0,(bit&4)!=0);
                }
                case 4->new Capacity(r.varInt(),r.varInt(),r.varInt());
                case 5->new End(readList(r));
                default->throw new ProtocolException("invalid stock work cut");
            };
            r.finish();return new StockWorkReceipt(dim,cut);
        }catch(IllegalArgumentException invalid){throw new ProtocolException("invalid stock work receipt");}
    }
    private static <E> E readEnum(PacketReader r,E[] values)throws ProtocolException{
        int ordinal=r.u8();if(ordinal>=values.length)throw new ProtocolException("invalid stock work ordinal");
        return values[ordinal];
    }
    private static void write(PacketWriter w,ChunkPos at){w.i32(at.x()).i32(at.z());}
    private static ChunkPos read(PacketReader r)throws ProtocolException{return new ChunkPos(r.i32(),r.i32());}
    private static void write(PacketWriter w,List<ChunkPos> list){w.varInt(list.size());for(var at:list)write(w,at);}
    private static List<ChunkPos> readList(PacketReader r)throws ProtocolException{
        int n=r.count(Math.min(MAX_POSITIONS,r.remaining()/8));var list=new ArrayList<ChunkPos>(n);
        for(int i=0;i<n;i++)list.add(read(r));return list;
    }
}
