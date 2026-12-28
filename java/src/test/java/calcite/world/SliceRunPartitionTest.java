package calcite.world;

import calcite.world.SavedMapRenderer.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Differential native rounded-column grouping, plus the actual saved PNG
 * owner over sparse MCA regions, in both traversal directions. */
public final class SliceRunPartitionTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static List<SliceSampling.Run> brute(Line line,int scale){
        var out=new ArrayList<SliceSampling.Run>();int width=(int)((line.blocks()-1)/scale+1);
        for(int pixel=0;pixel<width;pixel++){
            var cell=line.at((long)pixel*scale).chunk();
            if(!out.isEmpty()&&out.getLast().chunk().equals(cell)){
                var last=out.removeLast();out.add(new SliceSampling.Run(cell,last.from(),pixel+1));
            }else out.add(new SliceSampling.Run(cell,pixel,pixel+1));
        }
        return out;
    }
    private static List<SliceSampling.RegionRun> bruteRegions(List<SliceSampling.Run> runs,Set<ChunkPos> present){
        var result=new ArrayList<SliceSampling.RegionRun>();
        for(var run:runs){
            var region=new ChunkPos(run.chunk().regionX(),run.chunk().regionZ());
            if(!present.contains(region))continue;
            if(!result.isEmpty()&&result.getLast().region().equals(region)){
                var last=result.removeLast();result.add(new SliceSampling.RegionRun(region,last.from(),run.to()));
            }else result.add(new SliceSampling.RegionRun(region,run.from(),run.to()));
        }
        return result;
    }
    private static long differential(){
        int[] scales={1,2,3,5,7,15,16,17,31,64,127,512,1024};
        var random=new SplittableRandom(1744);long samples=0;
        for(int i=0;i<2400;i++){
            int x=random.nextInt(-29997000,29997000),z=random.nextInt(-29997000,29997000);
            var line=new Line(x,z,x+random.nextInt(-2400,2401),z+random.nextInt(-2400,2401));
            int scale=scales[i%scales.length];
            var cut=new SliceSampling(line,scale);var expected=brute(line,scale);samples+=cut.width;
            var actual=new ArrayList<SliceSampling.Run>();cut.chunks(0,cut.width).forEachRemaining(actual::add);
            check(actual.equals(expected),"chunk partition "+line+" scale "+scale);
            var present=new HashSet<ChunkPos>();for(var run:expected)if(random.nextBoolean())
                present.add(new ChunkPos(run.chunk().regionX(),run.chunk().regionZ()));
            // Exercise both sparse inversion and dense directory traversal.
            if(i%2==0)for(int j=0;j<128;j++)present.add(new ChunkPos(random.nextInt(-58000,58001),random.nextInt(-58000,58001)));
            var regions=cut.present(present);check(regions.equals(bruteRegions(expected,present)),"region partition/order "+line);
            for(var region:regions){
                var within=new ArrayList<SliceSampling.Run>();cut.chunks(region.from(),region.to()).forEachRemaining(within::add);
                check(within.equals(expected.stream().filter(r->r.chunk().regionX()==region.region().x()&&r.chunk().regionZ()==region.region().z()).toList()),"clipped chunk partition");
            }
        }
        // Exact border-scale diagonal: the former pixel walk would visit
        // 84,852,815 samples just to find these three physical regions.
        var huge=new Line(-30000000,-30000000,30000000,30000000);
        var sampling=new SliceSampling(huge,1);
        var present=Set.of(new ChunkPos(-58594,-58594),new ChunkPos(0,0),new ChunkPos(58593,58593),new ChunkPos(1,2));
        var regions=sampling.present(present);
        check(sampling.width==84852815&&regions.size()==3,"huge diagonal sparse regions");
        for(var r:regions){
            check(r.to()-r.from()<=726,"diagonal region bound");
            for(int i=r.from();i<r.to();i++){
                var p=huge.at(i);check(new ChunkPos(p.x()>>9,p.z()>>9).equals(r.region()),"huge native region membership");
            }
            if(r.from()>0){var p=huge.at(r.from()-1);check(!new ChunkPos(p.x()>>9,p.z()>>9).equals(r.region()),"first exact sample");}
            if(r.to()<sampling.width){var p=huge.at(r.to());check(!new ChunkPos(p.x()>>9,p.z()>>9).equals(r.region()),"last exact sample");}
        }
        return samples;
    }
    private static int physical(Path world)throws Exception{
        Path folder=world.resolve("region");
        int v=ChunkNbtDocument.DATA_VERSION_26_4_1;
        save(folder,doc(new ChunkPos(-1024,0),List.of(layer(3,all("sand"),all("plains"))),"minecraft:full",v));
        save(folder,doc(new ChunkPos(1024,0),List.of(layer(4,all("stone"),all("plains"))),"minecraft:full",v));
        save(folder,doc(new ChunkPos(0,0),List.of(layer(4,all("stone"),all("plains"))),"minecraft:full",v+1));
        save(folder,malformed(new ChunkPos(32,0)));
        var before=capture(world);int checked=0;
        for(boolean reverse:new boolean[]{false,true}){
            var line=reverse?new Line(16400,0,-16400,0):new Line(-16400,0,16400,0);
            var range=new HeightRange(48,79);
            var serial=SavedMapRenderer.drawSlice(folder,"minecraft:overworld",View.BLOCKS,line,range,1,null,1);
            var parallel=SavedMapRenderer.drawSlice(folder,"minecraft:overworld",View.BLOCKS,line,range,1,null,4);
            check(serial.chunks()==2&&serial.newer()==1&&serial.unreadable()==1,"physical sparse counters");
            check(serial.firstSavedHeights().orElseThrow().equals(reverse?new HeightRange(64,79):new HeightRange(48,63)),"first physical region follows line direction");
            for(int p=0;p<serial.image().getWidth();p++){
                int x=line.at(p).x();
                for(int up=0;up<32;up++){
                    int y=48+up;
                    int wanted=x>=-16384&&x<-16368&&y<64?rgb(0xe3d79b):x>=16384&&x<16400&&y>=64?rgb(0x797979):0;
                    // The stone map color is resolved by the pinned native palette.
                    if(x>=16384&&x<16400&&y>=64)wanted=0xff000000|SavedMapColors.BLOCKS[SavedMapColors.stateNumber(
                            VanillaWorldRegistries.v26_4_1().blockStates().decode(new calcite.wire.NbtCodec.StringTag("minecraft:stone")))];
                    check(serial.image().getRGB(p,31-up)==wanted&&parallel.image().getRGB(p,31-up)==wanted,"physical pixel "+x+","+y);
                    checked++;
                }
            }
            var a=new java.io.ByteArrayOutputStream();var b=new java.io.ByteArrayOutputStream();
            ImageIO.write(serial.image(),"png",a);ImageIO.write(parallel.image(),"png",b);
            check(Arrays.equals(a.toByteArray(),b.toByteArray()),"native PNG serial/parallel");
        }
        check(capture(world).equals(before),"source MCA modified");
        return checked;
    }
    public static void main(String[] args)throws Exception{
        long count=differential();var temp=Files.createTempDirectory("slice-native-runs");
        try{System.out.println("native slice exact: "+count+" differential sampled columns, 84852815-wide sparse planner, "+physical(temp)+" independent physical pixels");}
        finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
