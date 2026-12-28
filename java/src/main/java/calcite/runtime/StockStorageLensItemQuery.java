package calcite.runtime;

import java.util.Optional;
import calcite.wire.NbtCodec.CompoundTag;

/** Native #1788 selected deterministic storage/fixed-score predicate over a
 * positive stock item selector, reading only the already owned physical cut. */
record StockStorageLensItemQuery(String predicate,boolean inverted,int limit) {
    static Optional<StockStorageLensItemQuery> parse(String token){
        if(!token.startsWith("@e[")||!token.endsWith("]"))return Optional.empty();
        boolean item=false,limited=false,inverted=false;String name=null;int limit=Integer.MAX_VALUE;
        for(var part:token.substring(3,token.length()-1).split(",",-1)){
            var field=part.split("=",2);if(field.length!=2)return Optional.empty();
            String key=field[0].trim(),value=field[1].trim();
            if(key.equals("type")&&!item&&(value.equals("item")||value.equals("minecraft:item")||value.equals(":item")))item=true;
            else if(key.equals("predicate")&&name==null){
                inverted=value.startsWith("!");name=inverted?value.substring(1):value;
                if(!name.matches("[a-z0-9_.-]*:?[a-z0-9_./-]+")||name.contains(".."))return Optional.empty();
            }else if(key.equals("limit")&&!limited&&value.matches("[0-9]+")){
                try{limit=Integer.parseInt(value);}catch(NumberFormatException bad){return Optional.empty();}
                if(limit<1)return Optional.empty();limited=true;
            }else return Optional.empty();
        }
        return item&&name!=null?Optional.of(new StockStorageLensItemQuery(name,inverted,limit)):Optional.empty();
    }
    int count(PreparedCohortService.TicketedWorld world,StockBlockLoot.SelectedLensPredicate condition){
        if(world==null)throw new IllegalArgumentException("unowned storage-lens item cut");
        var cut=world.storageLensItemCut(false).orElseThrow(IllegalArgumentException::new);
        // Resolve at the command boundary, not when the function is parsed.
        try{return cut.count()==0||condition.matches()==inverted?0:(int)Math.min((long)limit,cut.count());}
        catch(StockBlockLoot.UnsupportedLoot refused){throw new IllegalArgumentException(refused);}
    }
    Optional<CompoundTag> first(PreparedCohortService.TicketedWorld world){
        if(limit!=1||world==null)return Optional.empty();
        var predicate=world.blockLoot().orElseThrow(IllegalArgumentException::new).selectedLensPredicate(this.predicate);
        var cut=world.storageLensItemCut(false).orElseThrow(IllegalArgumentException::new);
        if(cut.count()==0||predicate.matches()==inverted)return Optional.empty();
        return world.storageLensItemCut(true).map(PreparedCohortService.TicketedWorld.StorageLensItemCut::first);
    }
}
