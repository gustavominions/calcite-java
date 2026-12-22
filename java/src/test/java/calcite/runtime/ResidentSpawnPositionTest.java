package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ResidentSpawnPositionTest {
    private static final List<String> TYPES=List.of("cow","pig","chicken","sheep","mooshroom","zombie","blaze");
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static int id(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}

    public static void main(String[] args)throws Exception{
        int stone=id("stone");
        int count=VanillaWorldRegistries.v26_4_1().blockStates().size();
        var digest=MessageDigest.getInstance("SHA-256");
        for(int state=0;state<count;state++){
            int mask=0;
            for(var kind:TYPES){
                String type="minecraft:"+kind;
                boolean support=ResidentSpawnPosition.allows(type,state,0,0),feet=ResidentSpawnPosition.allows(type,stone,state,0);
                if(feet!=ResidentSpawnPosition.allows(type,stone,0,state))throw new AssertionError("head mismatch "+state);
                int bits=(support?1:0)|(feet?2:0);
                if(kind.equals("cow"))mask=bits;
                else if(kind.equals("blaze"))mask|=bits<<2;
                else if(bits!=mask)throw new AssertionError(kind+" spawn group "+state);
            }
            digest.update((byte)mask);
        }
        String sum=HexFormat.of().formatHex(digest.digest());
        if(count!=37840||!sum.equals("9b0640be1a964ecf671d270fda59777dec213de47d806dcb4968b5232107ecd7"))
            throw new AssertionError("resident placement vs native "+sum);
        if(ResidentSpawnPosition.allows("minecraft:zombie",count,0,0)||ResidentSpawnPosition.allows("custom:mob",stone,0,0))
            throw new AssertionError("unclassified type/state accepted");
        motionMatrix();
        owner();
        System.out.println(count+" spawn states across seven resident types, plus actual ticket-owned floor, feet and head checks");
    }

    private static void motionMatrix()throws Exception{
        String[] dirs={"down","up","north","south","west","east"};
        var states=VanillaWorldRegistries.v26_4_1().blockStates();var digest=MessageDigest.getInstance("SHA-256");
        for(String name:List.of("stone","piston","sticky_piston","piston_head","oak_slab","air","oak_fence"))
            for(int d=0;d<6;d++)for(boolean extend:new boolean[]{false,true})for(boolean source:new boolean[]{false,true})
                for(int eighths:new int[]{0,2,4,6,7,8}){
                    int moved=id(name);
                    if(name.contains("piston"))moved=states.decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),
                            "properties",new CompoundTag(Map.of("facing",new StringTag(dirs[(d+1)%6]))))));
                    var shape=new ResidentPistonShape(moved,d,eighths/8F,extend,source);
                    var line=new StringBuilder(shape.whole()?"1":"0");
                    for(var piece:shape.pieces())line.append(' ').append(piece.state()).append(':').append((int)(8*piece.x()))
                            .append(',').append((int)(8*piece.y())).append(',').append((int)(8*piece.z()));
                    digest.update(line.append('\n').toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                }
        String hex=HexFormat.of().formatHex(digest.digest());
        if(!hex.equals("5bf510aec3bf621847f838919cfec64c6bfc7a17fd3e66127cd5440722fd1116"))
            throw new AssertionError("1008 pinned moving_pieces/piston_whole results: "+hex);
        var one=ResidentPistonShape.read(new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),
                "blockState",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"))),"facing",new IntTag(11),
                "progress",new DoubleTag(.5),"extending",new IntTag(1),"source",new IntTag(256))));
        var two=ResidentPistonShape.read(new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),
                "blockState",new StringTag("minecraft:stone"),"facing",new DoubleTag(4.9),"progress",new IntTag(1),"source",new FloatTag(1.5F))));
        var three=ResidentPistonShape.read(new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),"facing",new StringTag("east"))));
        if(!new ResidentPistonShape(id("stone"),5,.5F,true,false).equals(one)
                ||!new ResidentPistonShape(id("stone"),4,1,false,true).equals(two)
                ||!new ResidentPistonShape(0,0,0,false,false).equals(three))throw new AssertionError("native piston load forms");
        for(int state=0;state<states.size();state++)digest.update((byte)(ResidentSpawnPosition.fullCollision(state)?1:0));
        if(!HexFormat.of().formatHex(digest.digest()).equals("e7a4dd503085451e40fe18c3536bdc2fa6259ed26ed9df252dbec27cb43a8bee"))throw new AssertionError("moved-block stock collision");
    }
    private static CompoundTag piston(int z,float progress){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:piston"),"x",new IntTag(6),"y",new IntTag(1),
                "z",new IntTag(z),"blockState",z==6?new CompoundTag(Map.of("Name",new StringTag("minecraft:stone"))):new StringTag("minecraft:stone"),
                "facing",z==6?new IntTag(5):new ByteTag((byte)5),"progress",new FloatTag(progress),"extending",new ByteTag((byte)1),"source",new ByteTag((byte)0)));
    }
    private static void owner()throws Exception{
        String[][] rows={{"stone","air","air"},{"stone","redstone_wire","air"},{"stone","air","water"},
                {"stone","air","sweet_berry_bush"},{"air","air","air"},{"stone","moving_piston","air"},{"magma_block","air","air"}};
        var states=VanillaWorldRegistries.v26_4_1().blockStates();
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        var column=new WorldChunk(0,16,ChunkProperties.vanilla26_4_1());
        for(int x=0;x<rows.length;x++)for(int y=0;y<3;y++){
            int state=id(rows[x][y]);palette.set(x,y,1,state);column.setBlock(x,y,1,state);
        }
        var pistons=new ArrayList<Tag>();
        for(int z=6;z<=12;z+=3){
            pistons.add(piston(z,(z-6)/6F));
            for(int x=5;x<=6;x++){
                palette.set(x,0,z,id("stone"));column.setBlock(x,0,z,id("stone"));
            }
            palette.set(6,1,z,id("moving_piston"));column.setBlock(6,1,z,id("moving_piston"));
        }
        var doc=ChunkNbtDocument.createFull(CENTER,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,pistons));
        var full=new FreshStockLighting.Full(ChunkPacket.fromWorld(CENTER,column,ChunkPacket.Light.fromLayers(List.of(),List.of()),List.of()),
                new SavedChunkTicks.Queues(List.of(),List.of()),doc.withTag(new CompoundTag(fields)));
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos pos){return pos.equals(CENTER)?Optional.of(full):Optional.empty();}
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated body,AtomicBoolean permitted){
                throw new AssertionError("spawn query generated "+pos);
            }
        };
        var names=new SavedChunkTicks.Names(){public int id(String s){throw new AssertionError(s);}public String name(int i){throw new AssertionError(i);}};
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError(p);},
                pool,false,new SavedChunkTicks(names,names),()->0L,new SavedChunkFeed.Dimension(0,16,false))){
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.PREGEN,33))));
            level.startWork(CENTER,true);pool.submit(()->{}).get(10,TimeUnit.SECONDS);level.startWork(CENTER,false);
            var world=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,256,new LivePlayWorld(level,false,e->{}),false,true);
            var shallowBody=new calcite.game.Vec3(2.5,1,1.5);
            if(!world.spawnFluidFree(shallowBody,.4,.7)||world.spawnFluidFree(shallowBody,.6,1)
                    ||world.spawnFluidFree(new calcite.game.Vec3(16,1,1),.6,1.8))
                throw new AssertionError("fluid in the inclusive top cell or missing chunk not observed");
            for(String kind:TYPES){
                String type="minecraft:"+kind;
                for(int x=0;x<rows.length;x++){
                    boolean expected=x==0||x==6&&kind.equals("blaze");
                    if(world.spawnPosition(type,new BlockPos(x,1,1))!=expected)throw new AssertionError(type+" at "+Arrays.toString(rows[x]));
                }
                for(int z=6;z<=12;z+=3){
                    var moving=new BlockPos(6,1,z);var behind=new BlockPos(5,1,z);
                    if(world.spawnPosition(type,moving)!=(z!=12)||world.canSpawnBody(moving,.6,1.4)!=(z==6)
                            ||!world.spawnPosition(type,behind)||world.canSpawnBody(behind,.6,1.4)!=(z==12))
                        throw new AssertionError(type+" at moving stone, progress "+(z-6)/6F);
                }
                if(world.spawnOriginOpen(new BlockPos(16,1,1)))throw new AssertionError("unheld origin");
                if(world.spawnPosition(type,new BlockPos(16,1,1)))throw new AssertionError("unheld column");
            }
        }
    }
}
