package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native ordered emitter lists, actual held light publication and cold Anvil
 * rows; the source-only A/B uses these same stock palette profiles. */
public final class StockBlockEmitterMapTest {
    static final LightStates STATES=LightStates.vanilla26_4_1();
    static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    record Scene(int id,int bottom,int sections,int profile){
        ChunkPos pos(){return new ChunkPos(id%2==0?-33+id:64+id,id%3==0?-65+id:31-id);}
    }
    static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static List<Scene> scenes(){
        var rows=new ArrayList<Scene>();
        for(int[] bounds:new int[][]{{-64,24},{0,16},{-16,4},{-2032,254}})for(int p=0;p<12;p++){
            if(bounds[1]==254&&p!=0&&p!=3&&p!=8)continue;
            rows.add(new Scene(rows.size(),bounds[0],bounds[1],p));
        }
        return rows;
    }
    static final int[] DARK={1,89,16005,16003,294,5474},GLOW={4926,9099,3828},MIXED={0,1,89,16005};
    static int state(int p,int section,int sections,int index,int seed){
        int top=sections-1;
        return switch(p){
            case 0 -> 0;
            case 1 -> section<sections/2+1?1:0;
            case 2 -> section==top?4926:0;
            case 3 -> section<sections/2?1:index%1031==seed%31?4926:index%311==0?9099:0;
            case 4 -> DARK[(index+section+seed)%6];
            case 5 -> section==top?GLOW[index%3]:1;
            case 6 -> section==top&&index==0?4926:1;
            case 7 -> section==top?100+index%127:1;
            case 8 -> section==top?(index*13)%37840:1;
            case 9 -> section==top?(index%31==0?4926:MIXED[index%4]):1;
            case 10 -> section==top&&index%7==0?9099:0;
            default -> section==top&&index%3==0?4926:0;
        };
    }
    static WorldChunk body(Scene s,boolean sub4){
        var c=new WorldChunk(s.bottom(),s.sections(),PROPS);
        for(int section=0;section<s.sections();section++){
            int first=state(s.profile(),section,s.sections(),0,s.id()+15);
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),first);
            for(int index=1;index<4096;index++){
                int v=state(s.profile(),section,s.sections(),index,s.id()+15);
                if(v!=first)palette.set(index,v);
            }
            if(sub4&&palette.bits()==4){
                var packed=palette.pack();var keys=packed.palette();
                if(keys.length>=2&&keys.length<=8){
                    palette=RuntimePalette.generatedBlocks(PROPS.stateCount(),keys,keys.length,4,packed.data(),true);
                    check(palette.storageBits()<4,"explicit narrow reference body");
                }
            }
            c.restoreSection(s.bottom()+16*section,palette,null);
        }
        return c;
    }
    static List<long[]> nativeRows()throws IOException{
        var rows=new ArrayList<long[]>();
        try(var raw=Objects.requireNonNull(StockBlockEmitterMapTest.class.getResourceAsStream("native-stock-block-emitters.tsv.gz"));
            var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(raw),StandardCharsets.US_ASCII))){
            String line;
            while((line=in.readLine())!=null){
                String[] h=line.split(" ");eq(Integer.parseInt(h[0]),rows.size()/3);eq(Integer.parseInt(h[1]),rows.size()%3);
                var values=new long[Integer.parseInt(h[2])];for(int j=0;j<values.length;j++)values[j]=Long.parseLong(in.readLine());
                rows.add(values);
            }
        }
        return rows;
    }
    static void exact(WorldChunk c,ChunkPos at,long[] row){
        var sources=StockBlockLightSources.collect(at,c,STATES);
        eq(sources,StockBlockLightSources.scalar(at,c,STATES));eq(sources.size(),row.length);
        for(int i=0;i<row.length;i++)eq(sources.get(i).pack(),row[i]);
    }
    static void firstEdits(Scene s,WorldChunk c){
        int top=s.bottom()+16*(s.sections()-1);
        c.setBlock(0,top,0,1);c.setBlock(15,top-1,15,3828);c.setBlock(0,s.bottom(),0,4926);
    }
    static void lastEdits(Scene s,WorldChunk c){
        int top=s.bottom()+16*(s.sections()-1);
        c.setBlock(15,top-1,15,1);c.setBlock(0,s.bottom(),0,1);
    }
    static void exactNative(List<long[]> rows){
        var scenes=scenes();eq(scenes.size(),39);eq(rows.size(),117);
        int total=0;
        for(var s:scenes){
            var c=body(s,false);
            exact(c,s.pos(),rows.get(s.id()*3));firstEdits(s,c);exact(c,s.pos(),rows.get(s.id()*3+1));
            lastEdits(s,c);exact(c,s.pos(),rows.get(s.id()*3+2));
            total+=rows.get(s.id()*3).length+rows.get(s.id()*3+1).length+rows.get(s.id()*3+2).length;
            if(s.sections()==4){
                // Actual controlled generated Sub4 reference path, including
                // width changes through the same edits.
                var narrow=body(s,true);
                exact(narrow,s.pos(),rows.get(s.id()*3));firstEdits(s,narrow);exact(narrow,s.pos(),rows.get(s.id()*3+1));
                lastEdits(s,narrow);exact(narrow,s.pos(),rows.get(s.id()*3+2));
            }
        }
        eq(total,107506);
        // Every local packed width, including named but unused duplicate
        // slots loaded from old NBT. Fully used/global paths are above.
        for(int width=4;width<=8;width++){
            int count=1<<width;int[] keys=new int[count];var raw=new BitStorage(width,4096);
            for(int i=0;i<count;i++)keys[i]=i%9==0?4926:1;
            for(int i=0;i<4096;i++)raw.set(i,(i*73)%count);
            var p=RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),new RuntimePalette.DiskData(keys,raw.words()));
            var c=new WorldChunk(-16,1,PROPS);c.restoreSection(-16,p,null);
            eq(StockBlockLightSources.collect(new ChunkPos(-1,-2),c,STATES),StockBlockLightSources.scalar(new ChunkPos(-1,-2),c,STATES));
        }
    }
    static void customFallback(){
        int id=STATES.stateCount();
        var props=PROPS.withAppendedStates(List.of(new ChunkProperties.CustomState(false,false,false,false,false)));
        var altered=STATES.withAppendedStates(List.of(new LightStates.CustomState(4926,0,12)));
        var c=new WorldChunk(0,2,props);c.setBlock(8,8,8,id);
        var light=new PersistentBlockLight(altered,(x,y,z)->(x>>4)==0&&(z>>4)==0?c.block(x&15,y,z&15):0);
        var at=new ChunkPos(0,0);light.initializeChunkSections(at,c);light.propagateChunk(at,c);light.runLightUpdates();
        eq(light.lightValue(new BlockPos(8,8,8)),12);eq(light.lightValue(new BlockPos(9,8,8)),11);
        light.propagateChunk(new ChunkPos(1,0),null);check(light.lightEnabled(new ChunkPos(1,0)),"missing column still enabled");
    }
    static ChunkNbtDocument doc(ChunkPos at,WorldChunk c){
        var d=ChunkNbtDocument.createFull(at,c.minY()>>4);
        for(int section=c.minY()>>4;section<c.maxYExclusive()>>4;section++)
            d=d.withSection(c.copySectionPalettes(ChunkSectionNbt.create(section),R.blockStates(),R.biomes()));
        return d;
    }
    static void save(Path root,ChunkNbtDocument d)throws IOException{
        var at=d.position();try(var f=AnvilRegionFile.open(root,at.regionX(),at.regionZ(),true)){d.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    static ChunkNbtDocument read(Path root,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(root,at.regionX(),at.regionZ())){return ChunkNbtDocument.readFrom(f,at).orElseThrow();}
    }
    static void hashStep(MessageDigest digest,LiveChunkLighting.Step step)throws Exception{
        for(var change:step.changes()){digest.update(change.packet().encode());digest.update(change.document().bytes());}
        for(var light:step.lights())digest.update(new ChunkPacket.LightUpdate(light.position(),light.snapshot()).encode());
    }
    static String physical(Path dir,List<long[]> rows)throws Exception{
        var scenes=scenes();var dim=new SavedChunkFeed.Dimension(-16,4,true);var live=new LiveChunkLighting(dim);
        var centers=List.of(new ChunkPos(-1,-1),new ChunkPos(64,0));var group=new ArrayList<SavedChunkFeed.LoadedChunk>();
        var digest=MessageDigest.getInstance("SHA-256");int n=0;
        int[] profiles={3,4,9,6,0,1,7,8,10,2,5,11,4,0,1,9,3,6};
        for(var center:centers)for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
            var at=new ChunkPos(center.x()+x,center.z()+z);
            var s=scenes.get(24+profiles[n++]);var c=body(s,false);var original=doc(at,c);save(dir,original);
            var cold=read(dir,at);check(Arrays.equals(original.bytes(),cold.bytes()),"physical source changed");
            var loaded=SavedChunkFeed.decodeStockForLighting(cold,dim);
            // The native fixture used its own world coordinates, so compare
            // those exact packed nodes after loading the same physical body.
            exact(loaded.world(),s.pos(),rows.get(s.id()*3));group.add(loaded);
        }
        live.arriveUnlit(group);hashStep(digest,live.finishStep());
        check(!live.hasReadyLight(),"held lighting must finish");
        for(var center:centers){
            var before=live.snapshot(center).orElseThrow();eq(before.tag().children().get("isLightOn"),new ByteTag((byte)1));
            save(dir,before);var cold=read(dir,center);check(Arrays.equals(before.bytes(),cold.bytes()),"published physical light changed");
            digest.update(live.packet(center).orElseThrow().encode());digest.update(SavedChunkFeed.decodeStock(cold,dim).packet().encode());
            // New held source on a chunk seam and its air neighbor. The
            // existing queue should expose the same levels before and after cold save.
            var emit=new BlockPos(center.x()*16+15,7,center.z()*16+8);var next=new BlockPos(emit.x()+1,emit.y(),emit.z());
            live.editBlock(next,0);live.editBlock(emit,9099);
            hashStep(digest,live.finishStep());eq(live.lightValue(false,emit),15);eq(live.lightValue(false,next),14);
            var d=live.snapshot(center).orElseThrow();save(dir,d);var reopened=read(dir,center);
            check(Arrays.equals(d.bytes(),reopened.bytes()),"edited cold light changed");
            digest.update(reopened.bytes());digest.update(SavedChunkFeed.decodeStock(reopened,dim).packet().encode());
            live.editBlock(emit,0);hashStep(digest,live.finishStep());check(live.lightValue(false,emit)<15,"removed source persisted");
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    // Escapes the assembled lists to prevent an allocation-elided scan.
    static volatile List<BlockPos> receipt;
    static void bench(boolean mapped)throws Exception{
        var scenes=scenes().subList(0,12);var bodies=scenes.stream().map(s->body(s,false)).toList();
        for(int n=0;n<80;n++)for(int j=0;j<bodies.size();j++)receipt=mapped?
                StockBlockLightSources.collect(scenes.get(j).pos(),bodies.get(j),STATES):
                StockBlockLightSources.scalar(scenes.get(j).pos(),bodies.get(j),STATES);
        var cpu=java.lang.management.ManagementFactory.getThreadMXBean();
        var alloc=(com.sun.management.ThreadMXBean)cpu;long tid=Thread.currentThread().threadId();
        var walls=new ArrayList<Long>();var cpus=new ArrayList<Long>();var allocations=new ArrayList<Long>();
        for(int batch=0;batch<8;batch++){
            long c=cpu.getCurrentThreadCpuTime(),a=alloc.getThreadAllocatedBytes(tid),t=System.nanoTime();
            for(int n=0;n<12;n++)for(int j=0;j<bodies.size();j++)receipt=mapped?
                    StockBlockLightSources.collect(scenes.get(j).pos(),bodies.get(j),STATES):
                    StockBlockLightSources.scalar(scenes.get(j).pos(),bodies.get(j),STATES);
            walls.add(System.nanoTime()-t);cpus.add(cpu.getCurrentThreadCpuTime()-c);allocations.add(alloc.getThreadAllocatedBytes(tid)-a);
        }
        var digest=MessageDigest.getInstance("SHA-256");var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        for(int j=0;j<bodies.size();j++){
            var list=mapped?StockBlockLightSources.collect(scenes.get(j).pos(),bodies.get(j),STATES):
                    StockBlockLightSources.scalar(scenes.get(j).pos(),bodies.get(j),STATES);
            out.writeInt(list.size());for(var pos:list)out.writeLong(pos.pack());
        }
        digest.update(bytes.toByteArray());
        String state=HexFormat.of().formatHex(digest.digest());
        eq(state,"ef099be09d9cb3afe915b7498f311c27b6ebc506b51d43a3b3ff3ccbbf6cf962");
        System.out.println("state="+state);
        System.out.println("wall="+walls+" cpu="+cpus+" alloc="+allocations);
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0){bench(args[0].equals("--mapped"));return;}
        var rows=nativeRows();exactNative(rows);customFallback();
        var dir=Files.createTempDirectory("stock-block-emitters");
        try{var digest=physical(dir,rows);
            eq(digest,"9e9303b4bc23c03c37a2e1b62cfcfdc6617f131298f4857a4656982b12e61bab");
            System.out.println("39 native profiles, 117 exact ordered lists, 107506 nodes; narrow reference, edits/removal, custom fallback; 18 physical cold source columns and 2 held seam edits; light="+digest);}
        finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
