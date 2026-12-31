package calcite.game;

import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.*;
import calcite.wire.NbtCodec.*;
import calcite.world.AnvilCompression;
import calcite.world.AnvilRegionFile;
import calcite.world.ChunkNbtDocument;
import calcite.world.SavedChunkTicks;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native due discovery + collect_fast_with_owner + next table +
 * pack/reopen/unpack. A physical sample of the cold owners goes through
 * the existing canonical tick NBT/Anvil path before collection resumes. */
public final class NativeTickSlotTest {
    static final long[] TIMES={101,101,102,103,104,105,106};
    static final int[] LIMITS={0,23,17,37,73,113,65536};
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean v,String message){if(!v)throw new AssertionError(message);}
    static int word(DataInputStream in)throws IOException{return Integer.reverseBytes(in.readInt());}
    static long wide(DataInputStream in)throws IOException{return Long.reverseBytes(in.readLong());}
    static List<ChunkPos> keys(DataInputStream in)throws IOException{
        int n=word(in);check(n>0&&n<=512,"native key count");var out=new ArrayList<ChunkPos>();
        for(int i=0;i<n;i++)out.add(ChunkPos.unpack(wide(in)));return List.copyOf(out);
    }
    static ScheduledBlockTicks setup(List<ChunkPos> keys){
        var level=new ScheduledBlockTicks();
        for(int i=0;i<keys.size();i++){
            var p=keys.get(i);int x=p.x()*16,z=p.z()*16;
            if(i%5==0){
                level.register(p,List.of(new Saved(1,new BlockPos(x,64,z),1,0),new Saved(1,new BlockPos(x+1,64,z),3,0)));
                level.unpack(p,100);
            }else level.register(p);
            check(level.schedule(new Tick(1,new BlockPos(x+2,64,z),101+i%3,i%3-1,0)),"live schedule");
            check(level.schedule(new Tick(1,new BlockPos(x+3,64,z),102+i%2,0,i%7)),"second live schedule");
        }
        return level;
    }
    static void refill(ScheduledBlockTicks level,List<ChunkPos> keys){
        for(int i=0;i<keys.size();i++)if(i%4==0){
            var p=keys.get(i);
            check(level.schedule(new Tick(1,new BlockPos(p.x()*16+4,65,p.z()*16+1),105,0,0)),"refill schedule");
        }
    }
    static List<Owned> readRun(DataInputStream in)throws IOException{
        int n=word(in);check(n>=0&&n<65537,"native run length");
        var run=new ArrayList<Owned>();
        for(int i=0;i<n;i++){
            var owner=ChunkPos.unpack(wide(in));int kind=word(in);var pos=new BlockPos(word(in),word(in),word(in));
            long trigger=wide(in);int priority=word(in);long sub=wide(in);
            run.add(new Owned(owner,new Tick(kind,pos,trigger,priority,sub)));
        }
        return run;
    }
    static Map<ChunkPos,List<Saved>> snap(DataInputStream in,ScheduledBlockTicks level,List<ChunkPos> keys,long time)throws IOException{
        int n=word(in);var next=new ArrayList<Map.Entry<Long,Long>>();
        for(int i=0;i<n;i++)next.add(Map.entry(wide(in),wide(in)));
        eq(level.nextTicks(),next);
        var saved=new LinkedHashMap<ChunkPos,List<Saved>>();
        for(var k:keys){
            var rows=new ArrayList<Saved>();int count=word(in);check(count>=0&&count<32,"native pending count");
            for(int i=0;i<count;i++)rows.add(new Saved(word(in),new BlockPos(word(in),word(in),word(in)),word(in),word(in)));
            eq(level.save(k,time).orElseThrow(),rows);saved.put(k,List.copyOf(rows));
        }
        return saved;
    }
    static List<Saved> cold(Path dir,ChunkPos at,long time,List<Saved> ticks,MessageDigest hash)throws Exception{
        var disk=new calcite.world.ChunkPos(at.x(),at.z());var codec=SavedChunkTicks.stockOwner();
        var doc=ChunkNbtDocument.createFull(disk,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.putAll(codec.pack(time,new SavedChunkTicks.Queues(ticks,List.of())).children());
        doc=doc.withTag(new CompoundTag(fields));
        try(var file=AnvilRegionFile.open(dir,disk.regionX(),disk.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,1);}
        try(var file=AnvilRegionFile.openReadOnly(dir,disk.regionX(),disk.regionZ())){
            var recovered=ChunkNbtDocument.readFrom(file,disk).orElseThrow();
            check(Arrays.equals(recovered.bytes(),doc.bytes()),"cold raw chunk tick bytes");
            var rows=codec.read(at,recovered.tag());eq(rows.blocks(),ticks);eq(rows.fluids(),List.of());
            hash.update(recovered.bytes());return rows.blocks();
        }
    }
    static String exact(Path dir)throws Exception{
        int chunks=0,drained=0,packRows=0,physical=0,nonempty=0;
        var hash=MessageDigest.getInstance("SHA-256");
        try(var raw=Objects.requireNonNull(NativeTickSlotTest.class.getResourceAsStream("native-tick-slot.bin.gz"));
            var in=new DataInputStream(new GZIPInputStream(raw))){
            eq(word(in),4);
            for(int scene=0;scene<4;scene++){
                eq(word(in),scene);var keys=keys(in);chunks+=keys.size();
                var ids=new HashMap<ChunkPos,Integer>();for(int i=0;i<keys.size();i++)ids.put(keys.get(i),i);
                var level=setup(keys);
                for(int step=0;step<TIMES.length;step++){
                    eq(word(in),step);if(step==3)refill(level,keys);
                    final int s=step;long time=TIMES[step];
                    var actual=level.collectReady(time,LIMITS[step],k->s>=5||(ids.get(k)+s)%3!=0,true);
                    eq(actual,readRun(in));drained+=actual.size();
                    var packed=snap(in,level,keys,time);packRows+=keys.size();
                    if(step==2){
                        var reopened=new ScheduledBlockTicks();
                        for(int i=0;i<keys.size();i++){
                            var k=keys.get(i);var rows=packed.get(k);
                            if(i==0||i==1||i==keys.size()/2||i==keys.size()-1){
                                rows=cold(dir,k,time,rows,hash);physical++;if(!rows.isEmpty())nonempty++;
                            }
                            reopened.register(k,rows);reopened.unpack(k,time);
                        }
                        level=reopened;snap(in,level,keys,time);packRows+=keys.size();
                    }
                }
                eq(level.count(),0L);
                eq(level.nextTicks(),List.of());
            }
            eq(in.read(),-1);
        }
        eq(chunks,638);eq(drained,1693);eq(packRows,5104);eq(physical,16);eq(nonempty,16);
        System.out.println("4 native trajectories, "+chunks+" chunks, "+drained+" actual drained ticks, "+packRows+" exact ordered pack rows, "+
                physical+" physical cold queues ("+nonempty+" nonempty), next table and cold continuation exact");
        return HexFormat.of().formatHex(hash.digest());
    }
    static void controls(){
        // Direct slot removal's old collection API accepts duplicate and
        // absent keys; it must still match the full iterator, including
        // wrapped removals which can shrink the table.
        var a=new ChunkTickTable();var b=new ChunkTickTable();
        for(int i=-400;i<=400;i++){long k=i*17L; a.put(k,k*31);b.put(k,k*31);}
        var chosen=new ArrayList<Long>();
        for(int i=-400;i<=400;i++)if(i%3!=0){chosen.add(i*17L);if(i%7==0)chosen.add(i*17L);}
        chosen.add(99999999L);
        var want=new ArrayList<Long>();var got=new ArrayList<Long>();
        for(var it=a.keySet().iterator();it.hasNext();){long k=it.next();if(chosen.contains(k)){want.add(k);it.remove();}}
        b.takeKeys(chosen,got::add);eq(got,want);eq(List.copyOf(a.entrySet()),List.copyOf(b.entrySet()));
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("native-tick-slot");
        try{
            controls();
            String digest=exact(dir);
            eq(digest,"de8ab1740f69e19945896139ad5fec0f6ff59f7f87facf3a69fb8156ebf1e94d");
            System.out.println("physical="+digest);
        }
        finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
