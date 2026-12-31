package calcite.world;

// Native Calcite post-processing and scheduled-tick semantics (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Native dry LeavesBlock post-generation scheduling calls. The original
 * mark order and every schedule attempt (even duplicates) are retained. */
public final class StockDryLeafPostMarks {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final Set<String> LEAVES=Set.of("minecraft:oak_leaves","minecraft:birch_leaves",
            "minecraft:spruce_leaves","minecraft:dark_oak_leaves","minecraft:acacia_leaves",
            "minecraft:azalea_leaves","minecraft:cherry_leaves");
    // Native updateFromNeighbourShapes, not scheduledDistance read order.
    private static final int[][] ORDER={{-1,0,0},{1,0,0},{0,0,-1},{0,0,1},{0,-1,0},{0,1,0}};
    private StockDryLeafPostMarks() {}
    public record Call(int state,calcite.game.BlockPos position) {}
    public record Plan(List<Call> calls){public Plan{calls=List.copyOf(calls);}}

    private static boolean empty(Tag value){return value==null||value instanceof ListTag list&&list.elements().isEmpty();}
    static boolean leaf(int state){
        return VanillaLeafStates.leaf(state)&&!VanillaLeafStates.wet(state)&&LEAVES.contains(R.blockName(R.blockType(state)));
    }
    private static boolean knownNeighbor(int state){
        if(state<0||state>=PROPERTIES.stateCount()||PROPERTIES.fluid(state)||SavedPostJoinFacts.dynamic(state))return false;
        String name=R.blockName(R.blockType(state));
        if(name.contains("mangrove"))return false;
        return !VanillaLeafStates.leaf(state)||leaf(state);
    }

    /** Current already held ordinary FULL only; this is not a proto promotion
     * gate. Any mixed mark list, unheld geometry or pending BE remains refused. */
    public static Optional<Plan> prepare(ChunkNbtDocument source,WorldChunk world){
        var fields=source.tag().children();
        if(source.sourceDataVersion()!=ChunkNbtDocument.DATA_VERSION_26_4_1
                ||!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(fields.get("DataVersion"))
                ||!SavedTerrainColumns.full(source)||!new ByteTag((byte)1).equals(fields.get("isLightOn"))
                ||world.minY()!=-64||world.sectionCount()!=24
                ||!LegacyProtoCompletion.emptyStructures(fields.get("structures"))
                ||!empty(fields.get("block_entities"))||!empty(fields.get("entities"))
                ||List.of("UpgradeData","retrogen","blending_data","calcite:provider_biomes").stream().anyMatch(fields::containsKey)
                ||!SavedPostProcessing.hasMarks(source))return Optional.empty();
        try{
            var marks=SavedPostProcessing.offsets(source,world.minY(),world.sectionCount());
            int count=0;var calls=new ArrayList<Call>();var at=source.position();
            for(int section=0;section<marks.size();section++)for(int packed:marks.get(section)){
                if(++count>1024)return Optional.empty();
                int x=packed&15,y=world.minY()+16*section+(packed>>4&15),z=packed>>8&15;
                if(x<=0||x>=15||z<=0||z>=15||y<=world.minY()||y>=world.maxYExclusive()-1)return Optional.empty();
                int state=world.block(x,y,z);if(!leaf(state))return Optional.empty();
                var pos=new calcite.game.BlockPos((at.x()<<4)+x,y,(at.z()<<4)+z);
                for(var d:ORDER){
                    int neighbor=world.block(x+d[0],y+d[1],z+d[2]);
                    if(!knownNeighbor(neighbor))return Optional.empty();
                    // Each native invocation calls scheduleTick independently.
                    // Membership suppression belongs to the real queue owner.
                    if(VanillaLeafStates.schedulesDistance(state,neighbor))calls.add(new Call(state,pos));
                }
            }
            return count>0?Optional.of(new Plan(calls)):Optional.empty();
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
}
