package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

/** Narrow passive dry copper-golem statue's native adjacent oxidation projection. */
public final class StockStatueWeathering {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String[] NAMES={"minecraft:copper_golem_statue","minecraft:exposed_copper_golem_statue",
            "minecraft:weathered_copper_golem_statue","minecraft:oxidized_copper_golem_statue"};
    private static final int[] NEXT=new int[R.blockStates().size()];
    static {
        Arrays.fill(NEXT,-1);
        int[] kinds=Arrays.stream(NAMES).mapToInt(R::blockTypeId).toArray();
        for(int s=0;s<NEXT.length;s++){
            int kind=R.blockType(s);
            for(int stage=0;stage<3;stage++)if(kind==kinds[stage]){
                var text=R.commandText(s);
                if(!text.contains("waterlogged=false"))break;
                var state=R.blockStates().encode(s);var id=new StringTag(NAMES[stage+1]);
                int next=R.blockStates().decode(state instanceof CompoundTag row?new CompoundTag(Map.of("id",id,
                        "properties",row.children().get("properties"))):id);
                if(!R.commandText(next).equals(NAMES[stage+1]+text.substring(NAMES[stage].length()))||
                        !R.hasBlockEntity(s)||!R.hasBlockEntity(next))
                    throw new IllegalStateException("stock statue weathering projection");
                NEXT[s]=next;break;
            }
        }
    }
    private StockStatueWeathering(){}
    public static int next(int state){return state>=0&&state<NEXT.length?NEXT[state]:-1;}
    /** No creation, deletion or rewrite of a BE; only its unique canonical passive row is retained. */
    static boolean held(SavedChunkFeed.LoadedChunk column,BlockPos pos,int before,int after,CompoundTag expected){
        if(column==null||expected==null||after<0||next(before)!=after||!pos.equals(BlockPos.unpack(pos.pack()))||
                !column.position().equals(pos.chunk())||pos.y()<column.world().minY()||pos.y()>=column.world().maxYExclusive()||
                column.world().block(pos.x()&15,pos.y(),pos.z()&15)!=before||!column.entityPositions().contains(pos))return false;
        var fields=expected.children();
        if(!Set.of("id","x","y","z","keepPacked","components").containsAll(fields.keySet())||
                !new StringTag("minecraft:copper_golem_statue").equals(fields.get("id"))||
                !at(expected,pos)||fields.containsKey("keepPacked")&&!new ByteTag((byte)0).equals(fields.get("keepPacked"))||
                fields.containsKey("components")&&!new CompoundTag(Map.of()).equals(fields.get("components"))||
                !(column.originalDocument().tag().children().get("block_entities") instanceof ListTag rows))return false;
        int count=0;
        for(var raw:rows.elements())if(raw instanceof CompoundTag row&&at(row,pos))
            if(++count!=1||!row.equals(expected))return false;
        return count==1;
    }
    private static boolean at(CompoundTag row,BlockPos pos){
        var fields=row.children();return new IntTag(pos.x()).equals(fields.get("x"))&&
                new IntTag(pos.y()).equals(fields.get("y"))&&new IntTag(pos.z()).equals(fields.get("z"));
    }
}
