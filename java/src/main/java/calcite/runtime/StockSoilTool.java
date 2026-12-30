package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.PlayerBlockUse.Face;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.StockItemTuning;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;

/** The two authentic stock CAL-434 soil transformer tables; no inline component authority. */
final class StockSoilTool {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Set<Integer> TILL=types("grass_block","dirt_path","dirt");
    private static final Set<Integer> FLATTEN=types("grass_block","dirt","podzol","coarse_dirt","mycelium","rooted_dirt");
    private static final Set<Integer> AIR=types("air","cave_air","void_air");
    private static final int COARSE=R.blockTypeId("minecraft:coarse_dirt"),ROOTED=R.blockTypeId("minecraft:rooted_dirt");
    private static final int DIRT=state("dirt"),FARM=state("farmland"),PATH=state("dirt_path");
    private static final Set<Integer> HOES=tools("hoe"),SHOVELS=tools("shovel");
    static final String TABLE="minecraft:till/rooted_dirt";
    private static Set<Integer> types(String... names){return java.util.Arrays.stream(names).map(n->R.blockTypeId("minecraft:"+n))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());}
    private static Set<Integer> tools(String kind){return java.util.stream.Stream.of("wooden","stone","copper","iron","golden","diamond","netherite")
            .map(n->StockItemData.id("minecraft:"+n+"_"+kind)).collect(java.util.stream.Collectors.toUnmodifiableSet());}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    record Plan(int state,String sound,boolean roots){}
    static boolean handles(int state){return state>=0&&state<R.blockStates().size()&&(TILL.contains(R.blockType(state))||FLATTEN.contains(R.blockType(state)));}
    static boolean candidate(Stack tool){return tool!=null&&(HOES.contains(tool.item())||SHOVELS.contains(tool.item()));}
    static Plan transform(int before,int above,Face face,boolean hoe){
        if(!handles(before))return null;
        int type=R.blockType(before);boolean air=above>=0&&above<R.blockStates().size()&&AIR.contains(R.blockType(above));
        if(hoe){
            if(face!=Face.DOWN&&air){
                if(TILL.contains(type))return new Plan(FARM,"minecraft:item.hoe.till",false);
                if(type==COARSE)return new Plan(DIRT,"minecraft:item.hoe.till",false);
            }
            // The second hoe provider has no face or above-block predicate.
            if(type==ROOTED)return new Plan(DIRT,"minecraft:item.hoe.till",true);
        }else if(face!=Face.DOWN&&air&&FLATTEN.contains(type))return new Plan(PATH,"minecraft:item.shovel.flatten",false);
        return null;
    }
    static Plan plan(int before,int above,Face face,Stack tool,Hand hand,Stack offhand,boolean shift,Mode mode){
        if(!candidate(tool)||tool.count()!=1||(mode!=Mode.SURVIVAL&&mode!=Mode.CREATIVE)||
                tool.patch().stream().anyMatch(c->c.component()!=Component.DAMAGE||c.value()==null)||
                !(ITEMS.effective(tool,Component.BLOCK_TRANSFORMER) instanceof StockItemTuning.Transformer t)||
                !(ITEMS.effective(tool,Component.MAX_DAMAGE) instanceof NumberValue max)||
                !(ITEMS.effective(tool,Component.DAMAGE) instanceof NumberValue damage)||
                damage.value()<0||damage.value()>=max.value())return null;
        if(hand==Hand.MAIN&&!shift&&offhand!=null&&ITEMS.effective(offhand,Component.BLOCKS_ATTACKS)!=null)return null;
        if(mode==Mode.SURVIVAL&&damage.value()>=max.value()-1)return null; // existing ordinary nonbreaking wear route
        boolean hoe=HOES.contains(tool.item());
        if(!t.name().equals(hoe?"minecraft:hoe":"minecraft:shovel"))return null;
        return transform(before,above,face,hoe);
    }
    static boolean valid(int before,int after){
        if(!handles(before))return false;int type=R.blockType(before);
        return after==FARM&&TILL.contains(type)||after==DIRT&&(type==COARSE||type==ROOTED)||after==PATH&&FLATTEN.contains(type);
    }
    static boolean verifiedLoot(Map<String,Object> documents){
        // Actual authored fixed one-item, one-roll block_interact root;
        // forbid any selected/lifted alternate context in the caller.
        return canonicalLoot(documents.get("till/rooted_dirt"));
    }
    private static boolean canonicalLoot(Object raw){
        // JSON numbers can be Integer/Long/Double depending on the parser.
        if(!(raw instanceof Map<?,?> m)||m.size()!=3||!"minecraft:block_interact".equals(m.get("type"))||!TABLE.equals(m.get("random_sequence"))||
                !(m.get("pools") instanceof List<?> ps)||ps.size()!=1||!(ps.getFirst() instanceof Map<?,?> p)||p.size()!=2||!one(p.get("rolls"))||
                !(p.get("entries") instanceof List<?> es)||es.size()!=1||!(es.getFirst() instanceof Map<?,?> e)||e.size()!=3||
                !"minecraft:item".equals(e.get("type"))||!"minecraft:hanging_roots".equals(e.get("name"))||
                !(e.get("modifier") instanceof Map<?,?> f)||f.size()!=2||!"minecraft:set_count".equals(f.get("type")))return false;
        return one(f.get("count"));
    }
    private static boolean one(Object value){return value instanceof calcite.data.JsonReader.NumberToken number ? number.text().equals("1") : value instanceof Number n&&n.doubleValue()==1.0;}
    static Stack roots(){return new Stack(StockItemData.id("minecraft:hanging_roots"),1,List.of());}
    record Drop(Vec3 position,Vec3 velocity){}
    /** Server pop_from_face uses exactly four level doubles, even with blockDrops false. */
    static Drop pop(BlockPos at,Face face,RandomGenerator random){
        BlockPos beside=face.neighbor(at);int sx=beside.x()-at.x(),sy=beside.y()-at.y(),sz=beside.z()-at.z();
        double px=at.x()+.5+(sx==0?random.nextDouble()*.5-.25:sx*.625);
        double py=at.y()+.5+(sy==0?random.nextDouble()*.5-.25:sy*.625)-.125;
        double pz=at.z()+.5+(sz==0?random.nextDouble()*.5-.25:sz*.625);
        double vx=sx==0?random.nextDouble()*.2-.1:sx*.1;
        double vy=sy==0?random.nextDouble()*.1:sy*.1+.1;
        double vz=sz==0?random.nextDouble()*.2-.1:sz*.1;
        return new Drop(new Vec3(px,py,pz),new Vec3(vx,vy,vz));
    }
    private StockSoilTool(){}
}
