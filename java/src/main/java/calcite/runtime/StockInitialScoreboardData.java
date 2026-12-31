package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Native plain initial scoreboard saved ordering only. No live
 * scoreboard, team, display, viewer, criterion or command is created. */
public final class StockInitialScoreboardData {
    private StockInitialScoreboardData(){}
    private static final int MAX_KEYS=16,MAX_SCORES=64;
    private static final Set<String> OBJECTIVE_FIELDS=Set.of("Name","DisplayName");
    private static final Set<String> SCORE_FIELDS=Set.of("Name","Objective","Score");
    public static CompoundTag packed(CompoundTag data)throws IOException{
        var fields=data.children();
        if(fields.isEmpty())return data;
        if(!Set.of("Objectives","PlayerScores").containsAll(fields.keySet())
                ||!(fields.get("Objectives") instanceof ListTag objectives)
                ||objectives.elementType()!=10||objectives.elements().isEmpty()||objectives.elements().size()>MAX_KEYS)
            throw new IOException("unsupported initial plaintext dummy scoreboard");
        var byName=new LinkedHashMap<String,CompoundTag>();
        for(var raw:objectives.elements()){
            if(!(raw instanceof CompoundTag row)||!row.children().keySet().equals(OBJECTIVE_FIELDS)
                    ||!(row.children().get("Name") instanceof StringTag key)||!key.value().matches("[a-zA-Z0-9_.-]{1,32}")
                    ||!(row.children().get("DisplayName") instanceof StringTag name)||name.value().length()>256
                    ||name.value().codePoints().anyMatch(c->c>=0xd800&&c<=0xdfff)||byName.containsKey(key.value()))
                throw new IOException("unsupported initial dummy objective");
            // Vanilla dummy/normal is omitted by native objective_tag.
            var nativeFields=new HashMap<String,Tag>();nativeFields.put("Name",key);nativeFields.put("DisplayName",name);
            byName.put(key.value(),new CompoundTag(nativeFields));
        }
        var byHolder=new LinkedHashMap<String,LinkedHashMap<String,CompoundTag>>();
        if(fields.containsKey("PlayerScores")){
            if(!(fields.get("PlayerScores") instanceof ListTag scores)||scores.elementType()!=10
                    ||scores.elements().isEmpty()||scores.elements().size()>MAX_SCORES)
                throw new IOException("unsupported initial dummy score list");
            for(var raw:scores.elements()){
                if(!(raw instanceof CompoundTag row)||!SCORE_FIELDS.containsAll(row.children().keySet())
                        ||!(row.children().get("Name") instanceof StringTag holder)||!holder.value().matches("#[a-zA-Z0-9_.+-]{1,39}")
                        ||!(row.children().get("Objective") instanceof StringTag objective)||!byName.containsKey(objective.value()))
                    throw new IOException("unsupported initial fake-holder score");
                var nativeFields=new HashMap<String,Tag>();
                nativeFields.put("Name",holder);nativeFields.put("Objective",objective);
                if(row.children().containsKey("Score")){
                    if(!(row.children().get("Score") instanceof IntTag value)||value.value()==0)
                        throw new IOException("unsupported noncanonical fake-holder score");
                    nativeFields.put("Score",value);
                }
                var held=byHolder.computeIfAbsent(holder.value(),ignored->new LinkedHashMap<>());
                if(held.putIfAbsent(objective.value(),new CompoundTag(nativeFields))!=null||byHolder.size()>MAX_KEYS)
                    throw new IOException("unsupported duplicate or oversized initial fake-holder scoreboard");
            }
        }
        // Share the existing exact native fastutil table projection; the
        // packing stream goes ascending, each holder's inner linked map
        // retains its insertion order. No command owner is instantiated.
        var out=new HashMap<String,Tag>();
        var orderedObjectives=new ArrayList<Tag>();
        for(String name:ObjectiveSuggestionNames.from(byName.keySet()).ascending())orderedObjectives.add(byName.get(name));
        out.put("Objectives",new ListTag(10,orderedObjectives));
        if(!byHolder.isEmpty()){
            var orderedScores=new ArrayList<Tag>();
            for(String holder:ObjectiveSuggestionNames.from(byHolder.keySet()).ascending())orderedScores.addAll(byHolder.get(holder).values());
            out.put("PlayerScores",new ListTag(10,orderedScores));
        }
        return new CompoundTag(out);
    }
}
