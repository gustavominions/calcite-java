package calcite.runtime;

import calcite.data.JsonReader.NumberToken;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.VanillaWorldRegistries;
import java.util.*;
import java.util.function.Function;

/** Selected passive bookshelf/comparator location predicates, not an arbitrary loot evaluator. */
final class StockPlacedAdvancements {
    private StockPlacedAdvancements(){}
    private static final String ID="minecraft:adventure/read_power_of_chiseled_bookshelf";
    private static final String SHELF="minecraft:chiseled_bookshelf",COMPARATOR="minecraft:comparator";
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int SHELF_TYPE=R.blockTypeId(SHELF);
    private enum Side {
        NORTH("north",0,-1),SOUTH("south",0,1),WEST("west",-1,0),EAST("east",1,0);
        final String facing;final int dx,dz;
        Side(String facing,int dx,int dz){this.facing=facing;this.dx=dx;this.dz=dz;}
    }
    private static final Map<Integer,Side> FACINGS=comparatorStates();
    private static Map<Integer,Side> comparatorStates(){
        var out=new HashMap<Integer,Side>();
        for(var side:Side.values())for(String mode:List.of("compare","subtract"))for(String powered:List.of("false","true")){
            var props=Map.<String,Tag>of("facing",new StringTag(side.facing),"mode",new StringTag(mode),"powered",new StringTag(powered));
            int state=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(COMPARATOR),"properties",new CompoundTag(props))));
            out.put(state,side);
        }
        return Map.copyOf(out);
    }
    private static boolean shelf(int state){
        return state>=0&&state<R.blockStates().size()&&R.blockType(state)==SHELF_TYPE;
    }
    enum Plan {
        SHELF_PLACED,COMPARATOR_PLACED;
        boolean holds(int state,BlockPos at,Function<BlockPos,OptionalInt> loaded){
            if(this==COMPARATOR_PLACED){
                var facing=FACINGS.get(state);
                if(facing==null)return false;
                // The exact native matched origin branch checks the block in facing direction.
                var neighbor=loaded.apply(at.offset(facing.dx,0,facing.dz));
                return neighbor.isPresent()&&shelf(neighbor.getAsInt());
            }
            if(!shelf(state))return false;
            // Native shelf predicate: south, north, east, west comparator, in that order.
            // Facing points back to the shelf. Missing/unheld is false, not synthetic air.
            for(var facing:Side.values()){
                var neighbor=loaded.apply(at.offset(-facing.dx,0,-facing.dz));
                if(neighbor.isPresent()&&FACINGS.get(neighbor.getAsInt())==facing)return true;
            }
            return false;
        }
    }
    /** Bind only the fixed verified stock declaration, including every term and offset. */
    static Plan exact(StockAdvancementCatalog.Listener row){
        if(!ID.equals(row.definition().id())||!"minecraft:placed_block".equals(row.criterion().trigger()))return null;
        return switch(row.criterion().name()){
            case "comparator" -> row.criterion().conditions().equals(EXPECT_COMPARATOR)?Plan.COMPARATOR_PLACED:null;
            case "chiseled_bookshelf" -> row.criterion().conditions().equals(EXPECT_SHELF)?Plan.SHELF_PLACED:null;
            default -> null;
        };
    }
    private static final Map<String,Object> EXPECT_COMPARATOR=expectedComparator(),EXPECT_SHELF=expectedShelf();
    private static Map<String,Object> match(String block,Side side){
        return side==null?Map.of("type","minecraft:match_block","blocks",block):
                Map.of("type","minecraft:match_block","blocks",block,"state",Map.of("facing",side.facing));
    }
    private static Map<String,Object> nearby(String block,Side predicate,int dx,int dz){
        var condition=predicate==null?Map.of("blocks",block):Map.of("blocks",block,"state",Map.of("facing",predicate.facing));
        return Map.of("type","minecraft:location_check",dx==0?"offsetZ":"offsetX",new NumberToken(Integer.toString(dx==0?dz:dx)),
                "predicate",Map.of("block",condition));
    }
    private static Map<String,Object> terms(boolean any,List<?> children){
        return Map.of("type",any?"minecraft:any_of":"minecraft:all_of","terms",children);
    }
    private static Map<String,Object> expectedComparator(){
        var cases=new ArrayList<Map<String,Object>>();
        for(var facing:Side.values())cases.add(terms(false,List.of(match(COMPARATOR,facing),nearby(SHELF,null,facing.dx,facing.dz))));
        return Map.of("location",terms(true,cases));
    }
    private static Map<String,Object> expectedShelf(){
        var cases=new ArrayList<Map<String,Object>>();
        for(var facing:Side.values())cases.add(nearby(COMPARATOR,facing,-facing.dx,-facing.dz));
        return Map.of("location",terms(false,List.of(match(SHELF,null),terms(true,cases))));
    }
}
