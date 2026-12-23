package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LiveNavigationSearchTest {
    private static final String EXPECTED="3d0a8b23761040827183a22abbf2465549c7084e7aa0d9208477dab1ec5d1df7";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final VanillaWorldRegistries VANILLA=VanillaWorldRegistries.v26_4_1();
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final int STONE=state("stone"),SLAB=state("oak_slab");
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private record Query(Vec3 from,Vec3 goal,double width,double height) {}
    private record Result(String hash,long checks,long nodes) {}

    public static void main(String[] args)throws Exception{
        boolean bench=args.length==1&&args[0].equals("--bench");
        try(var level=world()){
            var terrain=new Counting(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320));
            var navigation=new LiveMobNavigation(terrain);
            var queries=queries();
            var first=run(navigation,terrain,queries);
            if(!first.hash().equals(EXPECTED))throw new AssertionError("route bytes "+first);
            if(!bench){
                var from=new Vec3(-10.5,64,8.5);var goal=new Vec3(-1.5,64,8.5);
                var initial=navigation.path(from,goal,.6,1.8);
                if(initial.isEmpty())throw new AssertionError("missing route to block");
                var next=initial.getFirst();
                var column=level.editable(new ChunkPos(next.x()>>4,next.z()>>4)).orElseThrow().world();
                int localX=next.x()&15,localZ=next.z()&15;
                int low=column.block(localX,next.y(),localZ),high=column.block(localX,next.y()+1,localZ);
                column.setBlock(localX,next.y(),localZ,STONE);
                column.setBlock(localX,next.y()+1,localZ,STONE);
                var changed=navigation.path(from,goal,.6,1.8);
                if(!changed.isEmpty()&&changed.getFirst().equals(next))throw new AssertionError("path ignored changed collision");
                column.setBlock(localX,next.y(),localZ,low);
                column.setBlock(localX,next.y()+1,localZ,high);
                if(!run(navigation,terrain,queries).hash().equals(first.hash()))throw new AssertionError("stale route cache after restore");
                System.out.println("actual held collision: "+queries.size()+" routes, "+first.nodes()+" ordered steps, "+first.checks()+" stand queries, sha256 "+first.hash());
                System.out.println("ok");
                return;
            }

            var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
            long thread=Thread.currentThread().threadId();
            double[] cpu=new double[7],alloc=new double[7];
            for(int r=-3;r<cpu.length;r++){
                long c=mx.getCurrentThreadCpuTime(),a=mx.getThreadAllocatedBytes(thread);
                var result=run(navigation,terrain,queries);
                if(!first.equals(result))throw new AssertionError("unstable route");
                if(r>=0){cpu[r]=(mx.getCurrentThreadCpuTime()-c)/1e6;alloc[r]=(mx.getThreadAllocatedBytes(thread)-a)/(double)queries.size();}
            }
            Arrays.sort(cpu);Arrays.sort(alloc);
            System.out.printf(Locale.ROOT,"cpu_ms %.3f alloc_B_per_route %.1f checks %d nodes %d sha %s%n",
                    cpu[3],alloc[3],first.checks(),first.nodes(),first.hash());
        }
    }

    private static Result run(LiveMobNavigation navigation,Counting terrain,List<Query> queries)throws Exception{
        terrain.checks=0;
        var sha=MessageDigest.getInstance("SHA-256");
        var bytes=ByteBuffer.allocate(12);
        long nodes=0;
        for(var q:queries){
            var path=navigation.path(q.from(),q.goal(),q.width(),q.height());
            sha.update(ByteBuffer.allocate(4).putInt(path.size()).array());
            nodes+=path.size();
            for(var p:path){
                bytes.clear();bytes.putInt(p.x()).putInt(p.y()).putInt(p.z());sha.update(bytes.array());
            }
        }
        return new Result(HexFormat.of().formatHex(sha.digest()),terrain.checks,nodes);
    }

    private static List<Query> queries(){
        var out=new ArrayList<Query>();
        var rng=new Random(1605);
        for(int i=0;i<60;i++){
            var from=new Vec3(rng.nextInt(40)-20+.5,64,rng.nextInt(40)-20+.5);
            var target=new Vec3(rng.nextInt(48)-24+.5,64+rng.nextInt(2),rng.nextInt(48)-24+.5);
            double width=switch(i%4){case 0->.49;case 1->.6;case 2->.9;default->1.4;};
            double height=switch(i%4){case 0->.98;case 1->1.95;case 2->1.3;default->2.2;};
            out.add(new Query(from,target,width,height));
        }
        out.add(new Query(new Vec3(-10.5,64,8.5),new Vec3(-1.5,64,8.5),.6,1.8));
        out.add(new Query(new Vec3(15.5,64,-3.5),new Vec3(55.5,64,18.5),.6,1.8));
        return out;
    }

    private static TicketedStockLevel world()throws Exception{
        var store=new TicketedStockChunks.Storage(){
            private final Map<ChunkPos,ChunkNbtDocument> saved=new LinkedHashMap<>();
            public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
                if(!permit.get()||!saved.replace(p,before,after))throw new IOException("stale navigation fixture save");
            }
            public Optional<FreshStockLighting.Full> load(ChunkPos pos)throws IOException{
                var doc=ChunkNbtDocument.createFull(pos,-4);
                var tags=new LinkedHashMap<>(doc.tag().children());
                tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
                var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),0);
                var top=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,P.stateCount(),0);
                for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int px=(pos.x()<<4)+x,pz=(pos.z()<<4)+z;
                    if((pz!=8||px<-12||px>0)&&Math.floorMod(px*13+pz*7,37)==0)continue;
                    floor.set(x,15,z,STONE);
                    if(pz==8&&px>=-12&&px<=0)continue;
                    boolean wall=px==4&&Math.floorMod(pz,11)>2||pz==-4&&Math.floorMod(px,13)>4;
                    if(wall){top.set(x,0,z,STONE);top.set(x,1,z,STONE);}
                    else if(Math.floorMod(px*17+pz*11,19)==0)top.set(x,0,z,SLAB);
                    else if(Math.floorMod(px*3+pz*13,23)==0)top.set(x,0,z,STONE);
                }
                doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,VANILLA.blockStates(),floor));
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,VANILLA.blockStates(),top));
                var prior=saved.putIfAbsent(pos,doc);if(prior!=null)doc=prior;
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),EMPTY,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit){
                throw new AssertionError("no terrain generation");
            }
        };
        var level=TicketedStockReadinessTest.level(store);
        try{
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
            for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            return level;
        }catch(Exception e){level.close();throw e;}
    }

    private static final class Counting implements LiveItemEntities.World {
        private final LiveItemPhysics terrain;
        long checks;
        Counting(LiveItemPhysics terrain){this.terrain=terrain;}
        public boolean canStand(BlockPos p,double width,double height){checks++;return terrain.canStand(p,width,height);}
        public boolean available(ChunkPos p){return terrain.available(p);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return terrain.move(p,v);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return terrain.fluid(p);}
        public double groundFriction(Vec3 p){return terrain.groundFriction(p);}
        public int minY(){return terrain.minY();}
    }
    private static int state(String name){return VANILLA.blockStates().decode(new StringTag("minecraft:"+name));}
}
