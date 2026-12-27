package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * Immutable score projection of actual committed scoreboard data, with the
 * native LentBoard's 256 holder partitions. No mutation stamp or worker
 * settlement is manufactured; the saved owner supplies real immutable images.
 */
final class StockLentScoreIndex {
    private static final int PARTS=256, MOST_CHANGED=1024;
    private record Part(Map<String,Map<String,Integer>> scores) {}
    private static final Part EMPTY=new Part(Map.of());
    private final Set<String> objectives;
    private final Part[] parts;

    private StockLentScoreIndex(Set<String> objectives,Part[] parts){
        this.objectives=objectives;this.parts=parts;
    }
    static int part(String holder){
        int hash=holder.hashCode();
        return (hash^(hash>>16))&(PARTS-1); // native board_part
    }
    OptionalInt score(String holder,String objective){
        if(holder==null||objective==null)return OptionalInt.empty();
        var row=parts[part(holder)].scores.get(holder);
        Integer found=row==null?null:row.get(objective);
        return found==null?OptionalInt.empty():OptionalInt.of(found);
    }
    private static List<Tag> rows(CompoundTag data){
        return data.children().get("PlayerScores") instanceof ListTag list?list.elements():List.of();
    }
    private static Set<String> objectives(CompoundTag data){
        var known=new HashSet<String>();
        if(data.children().get("Objectives") instanceof ListTag list)
            for(Tag entry:list.elements())if(entry instanceof CompoundTag row
                    &&row.children().get("Name") instanceof StringTag name&&!name.value().isEmpty())known.add(name.value());
        return Set.copyOf(known);
    }
    private static String holder(CompoundTag row){
        return row.children().get("Name") instanceof StringTag name?name.value():"";
    }
    private static int value(CompoundTag row){
        return switch(row.children().get("Score")){
            case ByteTag n->n.value();case ShortTag n->n.value();case IntTag n->n.value();
            case LongTag n->(int)n.value();case FloatTag n->(int)n.value();case DoubleTag n->(int)n.value();
            case null,default->0;
        };
    }

    static StockLentScoreIndex build(CompoundTag data){return build(rows(data),objectives(data));}
    private static StockLentScoreIndex build(List<Tag> rows,Set<String> known){
        var holders=new HashMap<String,HashMap<String,Integer>>();
        for(Tag entry:rows)if(entry instanceof CompoundTag row
                &&row.children().get("Objective") instanceof StringTag name&&known.contains(name.value())){
            // Scope exactly matches the saved scoreboard reader: only
            // known objectives, last duplicate wins, missing score zero.
            holders.computeIfAbsent(holder(row),unused->new HashMap<>()).put(name.value(),value(row));
        }
        @SuppressWarnings("unchecked")
        HashMap<String,Map<String,Integer>>[] open=(HashMap<String,Map<String,Integer>>[])new HashMap<?,?>[PARTS];
        holders.forEach((holder,score)->{
            int at=part(holder);
            if(open[at]==null)open[at]=new HashMap<>();
            open[at].put(holder,Map.copyOf(score));
        });
        var parts=new Part[PARTS];
        for(int i=0;i<PARTS;i++)parts[i]=open[i]==null?EMPTY:new Part(Map.copyOf(open[i]));
        return new StockLentScoreIndex(known,parts);
    }

    /** Derive the changed holders from the actual immutable snapshots.
     * Scoreboard packed rows retain their tag objects for untouched entries.
     * If the objective vocabulary changes or a large image replacement
     * makes the changed span too broad, rebuild rather than guess. */
    StockLentScoreIndex refresh(CompoundTag before,CompoundTag after){
        if(before==after)return this;
        Set<String> known=before.children().get("Objectives")==after.children().get("Objectives")
                ?objectives:objectives(after);
        List<Tag> old=rows(before),next=rows(after);
        if(!known.equals(objectives))return build(next,known);
        if(old==next)return this;

        int prefix=0,shorter=Math.min(old.size(),next.size());
        while(prefix<shorter&&old.get(prefix)==next.get(prefix))prefix++;
        if(prefix==old.size()&&prefix==next.size())return this;
        int endOld=old.size(),endNext=next.size();
        while(endOld>prefix&&endNext>prefix&&old.get(endOld-1)==next.get(endNext-1)){endOld--;endNext--;}
        var changed=new HashSet<String>();
        if(endOld-prefix==endNext-prefix){
            // Position-preserving edits, including widely separated rows,
            // need not make the entire middle span dirty.
            for(int i=prefix,j=prefix;i<endOld;i++,j++){
                Tag a=old.get(i),b=next.get(j);
                if(a==b)continue;
                note(changed,a,known);note(changed,b,known);
                if(changed.size()>MOST_CHANGED)return build(next,known);
            }
        }else{
            // At least one insertion/removal. Common prefix/suffix already
            // proved; a conservative changed span preserves arbitrary
            // duplicate row order and direct physical checkpoint shapes.
            for(int i=prefix;i<endOld;i++){note(changed,old.get(i),known);if(changed.size()>MOST_CHANGED)return build(next,known);}
            for(int i=prefix;i<endNext;i++){note(changed,next.get(i),known);if(changed.size()>MOST_CHANGED)return build(next,known);}
        }
        if(changed.isEmpty())return this;

        // Reconstitute each changed holder in original row order, so
        // duplicate replacement/removal cannot leave an earlier value
        // shadowed incorrectly. Reuse every unaffected holder and part.
        var updated=new HashMap<String,HashMap<String,Integer>>();
        for(Tag entry:next)if(entry instanceof CompoundTag row
                &&row.children().get("Objective") instanceof StringTag name&&known.contains(name.value())){
            String h=holder(row);
            if(changed.contains(h))updated.computeIfAbsent(h,unused->new HashMap<>()).put(name.value(),value(row));
        }
        @SuppressWarnings("unchecked")
        HashMap<String,Map<String,Integer>>[] open=(HashMap<String,Map<String,Integer>>[])new HashMap<?,?>[PARTS];
        boolean changedValue=false;
        for(String h:changed){
            int at=part(h);
            var prior=parts[at].scores.get(h);
            var current=updated.get(h);
            if(Objects.equals(prior,current))continue; // metadata or duplicate edit with same value
            if(open[at]==null)open[at]=new HashMap<>(parts[at].scores);
            if(current==null)open[at].remove(h);else open[at].put(h,Map.copyOf(current));
            changedValue=true;
        }
        if(!changedValue)return this;
        Part[] made=parts.clone();
        for(int i=0;i<PARTS;i++)if(open[i]!=null)made[i]=open[i].isEmpty()?EMPTY:new Part(Map.copyOf(open[i]));
        return new StockLentScoreIndex(objectives,made);
    }
    private static void note(Set<String> changed,Tag entry,Set<String> known){
        if(entry instanceof CompoundTag row&&row.children().get("Objective") instanceof StringTag name
                &&known.contains(name.value()))changed.add(holder(row));
    }
}
