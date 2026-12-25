package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.world.*;
import java.nio.file.Path;
import java.util.*;

/** CAL-3259 generation seed selection at the actual stock command dispatch
 * boundary. Separate owner seeds are synthetic here: live dynamic plugin
 * world creation, slime and trial-spawner simulation remain separate. */
public final class WorldSeedOwnerTest {
    private static final long SERVER=20261207;
    private static final String HOME="minecraft:overworld",NETHER="minecraft:the_nether",END="minecraft:the_end";

    public static void main(String[] args)throws Exception{
        var seeds=Map.of(NETHER,5L,END,12L);
        var queries=new ArrayList<String>();
        var owner=new PreparedCohortService.TicketedWorld(){
            public TicketedStockLevel level(){return null;}
            public TicketedStockLevel level(String dimension){return null;}
            public OptionalLong generationSeed(String dimension){
                queries.add(dimension);
                Long seed=seeds.get(dimension);
                return seed==null?OptionalLong.empty():OptionalLong.of(seed);
            }
            public void tick(){}
            public void close(){}
        };
        var world=new StockPlayerCommands.World(SERVER,"normal");
        var player=player();
        for(var dimension:List.of(HOME,NETHER,END)){
            long seed=seeds.getOrDefault(dimension,SERVER);
            var got=StockPlayerCommands.execute("seed",List.of(player),4,true,4,world,0,dimension,Optional.empty(),owner).orElseThrow();
            var expect=StockPlayerCommands.execute("seed",List.of(player),4,true,4,new StockPlayerCommands.World(seed,"normal"),0,dimension,Optional.empty()).orElseThrow();
            require(Arrays.equals(got.getFirst(),expect.getFirst()),"exact seed response");
            checkSeed(got.getFirst(),seed);
        }
        for(var dim:List.of(NETHER,END)){
            var packets=StockExecuteCommand.execute("execute in "+dim+" run seed",4,true,player,List.of(player),owner,
                    (command,source,players)->StockPlayerCommands.execute(command,players,4,true,4,world,0,source.dimension(),Optional.empty(),owner)).orElseThrow();
            require(packets.size()==1,"one nested seed response");
            checkSeed(packets.getFirst(),seeds.get(dim));
        }
        require(queries.equals(List.of(HOME,NETHER,END,NETHER,END)),"owner queried from effective dimensions "+queries);
        var none=StockPlayerCommands.execute("seed",List.of(player),4,true,1,world,0,END,Optional.empty(),owner);
        require(none.isEmpty(),"unprivileged command");
        var silent=StockPlayerCommands.execute("seed",List.of(player),4,false,4,world,0,END,Optional.empty(),owner);
        require(silent.orElseThrow().isEmpty()&&queries.size()==5,"silent command avoids owner query");
        // Native can_have proof uses the selected world seed for initial decoration.
        // The existing WorldgenRandom primitive must remain deterministic; this does
        // not assert that initial animal spawning is implemented.
        var a=canHave(5);var b=canHave(12);var server=canHave(SERVER);
        require(a.size()>=4&&b.size()>=4&&!a.equals(b)&&!a.equals(server)&&!b.equals(server),"different seed decoration witnesses");

        String assets=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        String facts=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(assets!=null&&facts!=null){
            var surface=SurfaceAssets.open(Path.of(assets));var ff=Path.of(facts);
            for(int i=0;i<3;i++){
                String dimension=List.of(HOME,NETHER,END).get(i);
                long seed=List.of(SERVER,5L,12L).get(i);
                var stem=new CompoundTag(Map.of("type",new StringTag(dimension),"generator",
                        new CompoundTag(Map.of("type",new StringTag("minecraft:debug")))));
                var settings=new CompoundTag(Map.of("seed",new LongTag(seed),"generate_structures",new ByteTag((byte)0),
                        "dimensions",new CompoundTag(Map.of(dimension,stem))));
                var gen=StockWorldGeneration.open(settings,dimension,surface,null,ff,null,new SavedChunkFeed.Dimension(0,16,true));
                var spec=new TicketedStockWorld.Spec(gen,SavedChunkTicks.stockOwner(),o->{throw new AssertionError();},2,2,1,1,()->false,t->{});
                require(spec.generationSeed().orElseThrow()==seed,"real generator owner seed "+dimension);
            }
        }
        System.out.println("3 owner seed replies (server 20261207, seeds 5/12), 2 execute-in contexts, 3 real stock generator seeds when assets present, deterministic decoration masks "+a.size()+"/"+b.size()+"/"+server.size());
    }

    private static Set<ChunkPos> canHave(long seed){
        var out=new HashSet<ChunkPos>();
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            var r=WorldgenRandom.legacy(0);r.setDecorationSeed(seed,x*16,z*16);
            if(r.nextFloat()<.1f)out.add(new ChunkPos(x,z));
        }
        return out;
    }
    private static PreparedCohortService.Player player(){
        var zero=new Vec3(0,0,0);var pos=new Vec3(1,64,1);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"peer",1,HOME,motion);
    }
    private static void checkSeed(byte[] body,long seed)throws Exception{
        var content=(CompoundTag)PlayChatPresentation.decodeSystem(body).content();
        require(content.children().get("translate").equals(new StringTag("commands.seed.success")),"seed success translation");
        var bracket=(CompoundTag)((ListTag)content.children().get("with")).elements().getFirst();
        var shown=(CompoundTag)((ListTag)bracket.children().get("with")).elements().getFirst();
        var expected=new StringTag(Long.toString(seed));
        require(shown.children().get("text").equals(expected)&&shown.children().get("insertion").equals(expected),"seed text/insertion");
        require(((CompoundTag)shown.children().get("click_event")).children().get("value").equals(expected),"seed copy value");
    }
    private static void require(boolean b,String why){if(!b)throw new AssertionError(why);}
}
