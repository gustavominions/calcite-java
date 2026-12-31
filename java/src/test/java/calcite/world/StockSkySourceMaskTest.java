package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual native full source scan, immutable source cut and held lighting
 * physical round-trip. Baseline and candidate use the same real bodies. */
public final class StockSkySourceMaskTest {
    static final LightStates STATES=LightStates.vanilla26_4_1();
    static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    record Scene(int id,int bottom,int sections,int profile){}
    static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static List<Scene> scenes(){
        var rows=new ArrayList<Scene>();
        for(int[] bounds:new int[][]{{-64,24},{0,16},{-16,4},{-2032,254}})for(int p=0;p<12;p++){
            if(bounds[1]==254&&p!=0&&p!=1&&p!=8)continue;
            rows.add(new Scene(rows.size(),bounds[0],bounds[1],p));
        }
        return rows;
    }
    static final int[] SURFACE={89,294,16005,16003},SPARSE={0,0,89,16005,16003,294,4926,5474,9099},LIT={1,89,16005,9099,0};
    static int state(int p,int section,int sections,int index,int seed){
        int y=index/256,col=index%256,x=col%16,z=col/16,top=sections-1;
        return switch(p){
            case 0 -> 0;
            case 1 -> section==0?1:0;
            case 2 -> section==top?89:0;
            case 3 -> section==top?4926:section==0?1:0;
            case 4 -> section==top?16005:0;
            case 5 -> section==top?16003:0;
            case 6 -> section==top?(y==0&&col%4==0?16005:0):section==0&&col%5==0?89:0;
            case 7 -> {
                int ground=(x*17+z*13+seed*5)%(sections*16),at=16*section+y;
                yield at<ground?1:at==ground?SURFACE[(x+z)%4]:0;
            }
            case 8 -> (x*7+z*11+y*13+section*3+seed)%17==0?SPARSE[(x+y+z+section)%9]:0;
            case 9 -> switch(section%4){case 0->4926;case 1->0;case 2->16005;default->16003;};
            case 10 -> col%11==0&&y==15?1:y==0&&section%3==0?16003:0;
            default -> section==0?1:section==top&&y>=13?LIT[(x+2*z+y)%5]:0;
        };
    }
    static WorldChunk body(Scene s){
        var c=new WorldChunk(s.bottom(),s.sections(),PROPS);
        for(int section=0;section<s.sections();section++){
            int first=state(s.profile(),section,s.sections(),0,s.id()+15);
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),first);
            for(int index=1;index<4096;index++){
                int v=state(s.profile(),section,s.sections(),index,s.id()+15);
                if(v!=first)palette.set(index,v);
            }
            c.restoreSection(s.bottom()+16*section,palette,null);
        }
        return c;
    }
    static void compare(SkyLightSources src,String[] row){
        eq(row.length,259);eq(src.highestLowestSourceY(),Integer.parseInt(row[2]));
        for(int col=0;col<256;col++)eq(src.lowestSourceY(col%16,col/16),Integer.parseInt(row[3+col]));
    }
    static List<String[]> rows()throws IOException{
        try(var in=Objects.requireNonNull(StockSkySourceMaskTest.class.getResourceAsStream("native-sky-source-mask.tsv"))){
            return new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().map(s->s.split(" ")).toList();
        }
    }
    static void exact(List<String[]> trace){
        var scenes=scenes();eq(scenes.size(),39);eq(trace.size(),117);
        for(var s:scenes){
            var c=body(s);var sky=new SkyLightSources(c,STATES);
            var cut=c.skySourceCut();var detached=SkyLightSources.prepare(cut,STATES);
            sky.fillFrom();compare(sky,trace.get(s.id()*3));
            check(sky.install(detached),"valid worker cut refused");compare(sky,trace.get(s.id()*3));
            int b=s.bottom(),n=s.sections(),old=c.block(0,b,0);
            c.setBlock(0,b,0,old==1?0:1);check(!sky.install(detached),"stale worker cut accepted");
            c.setBlock(0,b,0,old);sky.fillFrom();compare(sky,trace.get(s.id()*3));
            for(int[] e:new int[][]{{0,b,0,16005},{15,b+n*16-1,15,89},{8,b+n*8,8,5474},
                    {0,b,0,0},{7,b+n*16-2,9,16003},{15,b+n*16-1,15,0}}){
                c.setBlock(e[0],e[1],e[2],e[3]);sky.update(e[0],e[1],e[2]);
            }
            compare(sky,trace.get(s.id()*3+1));
            sky.fillFrom();compare(sky,trace.get(s.id()*3+2));
            check(sky.install(SkyLightSources.prepare(c.skySourceCut(),STATES)),"valid post-edit cut");
            compare(sky,trace.get(s.id()*3+2));
        }
        // Custom appended state (different opacity and shape from stock);
        // ordinary legacy traversal and worker cut must remain equivalent.
        int custom=STATES.stateCount();
        var altered=STATES.withAppendedStates(List.of(new LightStates.CustomState(89,0,0),new LightStates.CustomState(16005,15,0)));
        var props=PROPS.withAppendedStates(List.of(new ChunkProperties.CustomState(false,false,false,false,true),
                new ChunkProperties.CustomState(false,false,false,false,true)));
        var chunk=new WorldChunk(-16,2,props);
        chunk.setBlock(5,-3,6,custom);chunk.setBlock(7,2,8,custom+1);
        var source=new SkyLightSources(chunk,altered);source.fillFrom();
        int[] values=vector(source);check(source.install(SkyLightSources.prepare(chunk.skySourceCut(),altered)),"custom worker cut");
        check(Arrays.equals(values,vector(source)),"custom fallback changed");eq(values[8*16+7],3);
    }
    static int[] vector(SkyLightSources sky){
        int[] out=new int[257];out[256]=sky.highestLowestSourceY();
        for(int col=0;col<256;col++)out[col]=sky.lowestSourceY(col%16,col/16);
        return out;
    }
    static ChunkNbtDocument doc(ChunkPos at,WorldChunk c){
        var doc=ChunkNbtDocument.createFull(at,c.minY()>>4);
        for(int section=c.minY()>>4;section<c.maxYExclusive()>>4;section++)
            doc=doc.withSection(c.copySectionPalettes(ChunkSectionNbt.create(section),R.blockStates(),R.biomes()));
        return doc;
    }
    static void save(Path root,ChunkNbtDocument d)throws IOException{
        var at=d.position();try(var f=AnvilRegionFile.open(root,at.regionX(),at.regionZ(),true)){
            d.writeTo(f,AnvilCompression.DEFLATE,1);
        }
    }
    static ChunkNbtDocument read(Path root,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(root,at.regionX(),at.regionZ())){
            return ChunkNbtDocument.readFrom(f,at).orElseThrow();
        }
    }
    static String physical(Path dir,List<String[]> trace)throws Exception{
        var scenes=scenes();var dim=new SavedChunkFeed.Dimension(-16,4,true);var live=new LiveChunkLighting(dim);
        var centers=List.of(new ChunkPos(-1,-1),new ChunkPos(64,0));var group=new ArrayList<SavedChunkFeed.LoadedChunk>();
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        for(var center:centers)for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(center.x()+x,center.z()+z);var s=scenes.get(24+(n++%12));var c=body(s);
            var raw=doc(at,c);save(dir,raw);
            var cold=read(dir,at);check(Arrays.equals(raw.bytes(),cold.bytes()),"physical source changed");
            var loaded=SavedChunkFeed.decodeStockForLighting(cold,dim);
            var src=new SkyLightSources(loaded.world(),STATES);src.fillFrom();compare(src,trace.get(s.id()*3));
            check(src.install(SkyLightSources.prepare(loaded.world().skySourceCut(),STATES)),"physical worker source cut");
            compare(src,trace.get(s.id()*3));group.add(loaded);
        }
        var jobs=new AtomicInteger();var workers=ConcurrentHashMap.<Long>newKeySet();var barrier=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)){
            live.publishSourceOwners(at->at.x()<32?1:2,task->pool.execute(()->{
                workers.add(Thread.currentThread().threadId());
                if(jobs.incrementAndGet()<=2)try{barrier.await(5,TimeUnit.SECONDS);}
                catch(Exception failure){throw new AssertionError(failure);}
                task.run();
            }));
            live.arriveUnlit(group);var first=live.finishStep();
            check(jobs.get()>=2&&workers.size()==2&&!live.hasReadyLight(),"actual two source workers");
            for(var change:first.changes()){digest.update(change.packet().encode());digest.update(change.document().bytes());}
            for(var center:centers){
                var d=live.snapshot(center).orElseThrow();
                eq(d.tag().children().get("isLightOn"),new ByteTag((byte)1));save(dir,d);
                var cold=read(dir,center);check(Arrays.equals(d.bytes(),cold.bytes()),"published physical light changed");
                digest.update(live.packet(center).orElseThrow().encode());digest.update(SavedChunkFeed.decodeStock(cold,dim).packet().encode());
                live.editBlock(new BlockPos(center.x()*16+8,7,center.z()*16+8),9099);
                live.editBlock(new BlockPos(center.x()*16+7,8,center.z()*16+8),89);
                var step=live.finishStep();check(!step.changes().isEmpty(),"ordinary light edits absent");
                for(var change:step.changes()){digest.update(change.packet().encode());digest.update(change.document().bytes());}
                var finalDoc=live.snapshot(center).orElseThrow();save(dir,finalDoc);
                var reopened=read(dir,center);check(Arrays.equals(finalDoc.bytes(),reopened.bytes()),"edited cold light changed");
                digest.update(reopened.bytes());digest.update(SavedChunkFeed.decodeStock(reopened,dim).packet().encode());
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    static void hashVector(MessageDigest digest,int[] data)throws IOException{
        var out=new ByteArrayOutputStream();var w=new DataOutputStream(out);
        for(int v:data)w.writeInt(v);digest.update(out.toByteArray());
    }
    static void bench()throws Exception{
        var scenes=scenes().subList(0,12);
        var bodies=new ArrayList<WorldChunk>();var source=new ArrayList<SkyLightSources>();var cuts=new ArrayList<WorldChunk.SkySourceCut>();
        for(var scene:scenes){
            var c=body(scene);bodies.add(c);source.add(new SkyLightSources(c,STATES));cuts.add(c.skySourceCut());
        }
        var prepared=new SkyLightSources.Prepared[cuts.size()];
        for(int n=0;n<120;n++){for(var sky:source)sky.fillFrom();for(int j=0;j<cuts.size();j++)prepared[j]=SkyLightSources.prepare(cuts.get(j),STATES);}
        var cpu=java.lang.management.ManagementFactory.getThreadMXBean();
        var alloc=(com.sun.management.ThreadMXBean)cpu;long tid=Thread.currentThread().threadId();
        var fill=new ArrayList<Long>();var fc=new ArrayList<Long>();var fa=new ArrayList<Long>();
        var prep=new ArrayList<Long>();var pc=new ArrayList<Long>();var pa=new ArrayList<Long>();
        for(int batch=0;batch<8;batch++){
            long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(tid),t=System.nanoTime();
            for(int n=0;n<20;n++)for(var sky:source)sky.fillFrom();
            fill.add(System.nanoTime()-t);fc.add(cpu.getCurrentThreadCpuTime()-c);fa.add(alloc.getThreadAllocatedBytes(tid)-a);
            c=cpu.getCurrentThreadCpuTime();a=alloc.getThreadAllocatedBytes(tid);t=System.nanoTime();
            for(int n=0;n<20;n++)for(int j=0;j<cuts.size();j++)prepared[j]=SkyLightSources.prepare(cuts.get(j),STATES);
            prep.add(System.nanoTime()-t);pc.add(cpu.getCurrentThreadCpuTime()-c);pa.add(alloc.getThreadAllocatedBytes(tid)-a);
        }
        var digest=MessageDigest.getInstance("SHA-256");
        for(int j=0;j<source.size();j++){
            int[] v=vector(source.get(j));hashVector(digest,v);
            check(source.get(j).install(prepared[j]),"bench cut");check(Arrays.equals(v,vector(source.get(j))),"bench source differs");
        }
        String state=HexFormat.of().formatHex(digest.digest());
        eq(state,"e6191959f0aa7d4ac3d275e8c411fd3ab723eed700d0a18b0db7b514908aeb98");
        System.out.println("state="+state);
        System.out.println("fill wall="+fill+" cpu="+fc+" alloc="+fa);
        System.out.println("prepare wall="+prep+" cpu="+pc+" alloc="+pa);
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0&&args[0].equals("--bench")){bench();return;}
        var trace=rows();exact(trace);
        var dir=Files.createTempDirectory("stock-sky-source-mask");
        try{var digest=physical(dir,trace);
            eq(digest,"f49ae77e33d600a85a4a11fc356567b79af724426759869c7713eba680d715ef");
            System.out.println("39 actual native palette profiles, 117 full source vectors, 30069 thresholds; immutable cut/edits; 18 physical cold source columns and 2 held worker lit/cold/edit centers; light="+digest);
        }finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
