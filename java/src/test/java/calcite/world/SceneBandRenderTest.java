package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Actual saved terrain, transparent shapes and boxed structures across native band boundaries. */
public final class SceneBandRenderTest {
    private static final int WIDTH=103,HEIGHT=521;
    private static void check(boolean pass,String why){if(!pass)throw new AssertionError(why);}
    private static void fixture(Path region)throws Exception{
        var palette=List.<Tag>of(id("air"),id("stone"),id("glass"),id("water"),id("oak_slab"),id("oak_fence"),id("grass_block"));
        var biomes=grid(List.of(id("plains"),id("forest")),1,1,(x,y,z)->x<8?0:1);
        for(int cz=-1;cz<=0;cz++)for(int cx=-1;cx<=0;cx++){
            var pos=new ChunkPos(cx,cz);
            var t=grid(palette,4,1,(x,y,z)->{
                if(y<2+(x+z)/6)return 1;
                if(y==2+(x+z)/6)return (x%4==0)?4:6;
                if(x==2&&z>=3&&z<=10&&y<11)return 2;
                if(x==9&&y<8&&z>=8&&z<=13)return 3;
                if(z==12&&x>=3&&x<=11&&y<12)return 5;
                return 0;
            });
            var upper=grid(palette,4,1,(x,y,z)->x==8&&z==8&&y<=3?1:0);
            var d=doc(pos,List.of(layer(3,t,biomes),layer(5,upper,biomes)),"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1);
            if(cx==0&&cz==0){
                var a=new CompoundTag(Map.of("id",id("jigsaw"),"BB",new IntArrayTag(new int[]{-4,49,-6,4,66,4})));
                var b=new CompoundTag(Map.of("id",id("jigsaw"),"BB",new IntArrayTag(new int[]{4,56,4,10,82,10})));
                var start=new CompoundTag(Map.of("id",new StringTag("test:band"),"Children",new ListTag(10,List.of(a,b))));
                var fields=new LinkedHashMap<>(d.tag().children());
                fields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of("test:band",start)))));
                d=d.withTag(new CompoundTag(fields));
            }
            save(region,d);
        }
    }
    private static byte[] png(BufferedImage image)throws Exception{
        var out=new ByteArrayOutputStream();
        check(ImageIO.write(image,"png",out),"PNG encode");
        return out.toByteArray();
    }
    private static String digest(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static String pixelDigest(BufferedImage image)throws Exception{
        var pixels=image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());
        var bytes=ByteBuffer.allocate(pixels.length*4);
        for(int pixel:pixels)bytes.putInt(pixel);
        return digest(bytes.array());
    }
    private static void scheduler()throws Exception{
        var gate=new CountDownLatch(4);
        var threads=ConcurrentHashMap.<Thread>newKeySet();
        var done=new AtomicInteger();
        int[] visits=new int[521];
        SceneBands.run(521,4,(first,rows)->{
            threads.add(Thread.currentThread());
            if(first<32){
                gate.countDown();
                try{check(gate.await(5,TimeUnit.SECONDS),"four bands not active together");}
                catch(InterruptedException failure){throw new AssertionError(failure);}
            }
            if(first>=512)check(done.get()>=64,"next group began before first 64 bands finished");
            for(int y=first;y<first+rows;y++)visits[y]++;
            done.incrementAndGet();
        });
        check(threads.size()==4&&done.get()==66,"native partition/concurrent width");
        check(Arrays.stream(visits).allMatch(n->n==1),"rows not owned exactly once");
        for(var thread:threads)thread.join(1_000);
        check(threads.stream().noneMatch(Thread::isAlive),"worker leaked after successful draw");

        var entered=new CountDownLatch(2);
        var active=new AtomicInteger();
        var canceled=new AtomicBoolean();
        var failure=new AtomicReference<Throwable>();
        var coordinator=Thread.ofPlatform().start(()->{
            try{
                SceneBands.run(64,2,(first,rows)->{
                    active.incrementAndGet();entered.countDown();
                    try{new CountDownLatch(1).await(5,TimeUnit.SECONDS);}
                    catch(InterruptedException stopped){Thread.currentThread().interrupt();SceneBands.check();}
                    finally{active.decrementAndGet();}
                });
                throw new AssertionError("interrupted draw returned a picture");
            }catch(CancellationException expected){
                canceled.set(Thread.currentThread().isInterrupted()&&active.get()==0);
            }catch(Throwable problem){failure.set(problem);}
        });
        check(entered.await(5,TimeUnit.SECONDS),"cancel fixture did not start");
        coordinator.interrupt();coordinator.join(10_000);
        check(!coordinator.isAlive()&&canceled.get()&&failure.get()==null,
                "owner released before cancel workers joined or interrupt lost: "+failure.get());
    }
    public static void main(String[] args)throws Exception{
        scheduler();
        var root=Files.createTempDirectory("scene-bands");var region=root.resolve("region");
        try{
            fixture(region);
            var before=capture(root);
            var camera=new Camera(38,22,48.,null);
            for(boolean boxes:new boolean[]{false,true}){
                var scene=SavedSceneRenderer.read(region,"minecraft:overworld",View.BLOCKS,null,null,null,boxes);
                check(scene.chunks()==4&&scene.structureBoxes().size()==(boxes?1:0),"real saved scene coverage");
                var lens=scene.lens(camera,WIDTH,HEIGHT);
                var expected=boxes?"b5f1418f2090f20ba3acde0d4e3d2ac7ddfdd3dd14d5070665bc21d1426d7c58":
                        "0868aef6afdf4e0a8bca05b8e2a302f8b3236c8bc28d9036be9ff7853177bffb";
                // The digest is sealed with the production serial renderer before introducing bands.
                var serial=scene.draw(lens,WIDTH,HEIGHT,1);
                check(pixelDigest(serial).equals(expected),"pre-port exact pixel digest");
                byte[] encoded=png(serial);
                for(int workers:new int[]{2,4}){
                    var image=scene.draw(lens,WIDTH,HEIGHT,workers);
                    check(pixelDigest(image).equals(expected)&&Arrays.equals(encoded,png(image)),
                            "different pixels or PNG bytes with "+workers+" workers");
                }
                check(Arrays.equals(encoded,png(scene.draw(lens,WIDTH,HEIGHT))),"production worker selection differs");
                System.out.println((boxes?"structure":"plain")+" scene "+expected+", "+encoded.length+" PNG bytes");
            }
            check(capture(root).equals(before),"scene changed its source world");
            System.out.println("native 8-row/64-band owner: 66 bands, 107326 exact pixels, 1/2/4 workers, cancel joins all");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
