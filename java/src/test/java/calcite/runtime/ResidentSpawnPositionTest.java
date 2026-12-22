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
        owner();
        System.out.println(count+" spawn states across seven resident types, plus actual ticket-owned floor, feet and head checks");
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
        var doc=ChunkNbtDocument.createFull(CENTER,0).withSection(ChunkSectionNbt.create(0).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,palette));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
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
            var world=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,256);
            for(String kind:TYPES){
                String type="minecraft:"+kind;
                for(int x=0;x<rows.length;x++){
                    boolean expected=x==0||x==6&&kind.equals("blaze");
                    if(world.spawnPosition(type,new BlockPos(x,1,1))!=expected)throw new AssertionError(type+" at "+Arrays.toString(rows[x]));
                }
                if(world.spawnPosition(type,new BlockPos(16,1,1)))throw new AssertionError("unheld column");
            }
        }
    }
}
