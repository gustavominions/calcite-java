package calcite.world;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.random.RandomGenerator;

/** Native selected ordinary sweet berry, nether wart and cocoa age branches.
 * Their stock state projections are resolved once, not reconstructed as NBT
 * at each selected tick. No other plant family is owned here. */
public final class StockDryAgeTick {
    private enum Rule {
        BERRY(5),WART(10),COCOA(5);
        final int bound;
        Rule(int bound){this.bound=bound;}
    }
    private record Entry(Rule rule,VanillaAgeTick.Result quiet,VanillaAgeTick.Result grown){}
    private record Family(int first,Entry[] entries){
        Entry get(int state){
            int offset=state-first;
            return offset>=0&&offset<entries.length?entries[offset]:null;
        }
    }
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final Family BERRY=family(Rule.BERRY,"sweet_berry_bush",3,new String[]{""});
    private static final Family WART=family(Rule.WART,"nether_wart",3,new String[]{""});
    private static final Family COCOA=family(Rule.COCOA,"cocoa",2,
            new String[]{",facing=north",",facing=east",",facing=south",",facing=west"});
    private StockDryAgeTick(){}
    private static int state(String block,int age,String suffix){
        return BlockStateSyntax.parse(R,block+"[age="+age+suffix+"]",false).state();
    }
    private static Family family(Rule rule,String block,int last,String[] faces){
        var ids=new int[faces.length][last+1];int min=Integer.MAX_VALUE,max=-1;
        for(int face=0;face<faces.length;face++)for(int age=0;age<=last;age++){
            int id=state(block,age,faces[face]);
            if(R.blockType(id)!=R.blockTypeId("minecraft:"+block))throw new IllegalStateException("stock dry age type");
            ids[face][age]=id;min=Math.min(min,id);max=Math.max(max,id);
        }
        var entries=new Entry[max-min+1];
        for(int face=0;face<faces.length;face++)for(int age=0;age<=last;age++){
            int id=ids[face][age];
            if(entries[id-min]!=null)throw new IllegalStateException("duplicate dry age state");
            entries[id-min]=new Entry(rule,new VanillaAgeTick.Result(id,false),
                    age==last?null:new VanillaAgeTick.Result(ids[face][age+1],rule==Rule.BERRY));
        }
        if(entries.length!=faces.length*(last+1)||Arrays.stream(entries).anyMatch(e->e==null))
            throw new IllegalStateException("noncontiguous stock dry age family");
        return new Family(min,entries);
    }
    /** Null means not one of these stock families. A quiet selected tick
     * returns its immutable precomputed same-state result, without fallthrough. */
    public static VanillaAgeTick.Result tick(int state,BooleanSupplier brightAbove,RandomGenerator random){
        Entry entry=BERRY.get(state);
        if(entry==null)entry=WART.get(state);
        if(entry==null)entry=COCOA.get(state);
        if(entry==null)return null;
        Rule rule=entry.rule;
        // Cocoa consumes its chance draw before checking the mature age.
        if(rule==Rule.COCOA){
            if(random.nextInt(rule.bound)!=0||entry.grown==null)return entry.quiet;
        }else if(entry.grown==null||random.nextInt(rule.bound)!=0)return entry.quiet;
        if(rule==Rule.BERRY&&!brightAbove.getAsBoolean())return entry.quiet;
        return entry.grown;
    }
}
