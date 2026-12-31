package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.BlockStateSyntax;
import calcite.world.StockItemData;
import calcite.world.VanillaStemTick;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.Set;
import java.util.random.RandomGenerator;

/** Direct stock BoneMealItem.growCrop branches. No dispenser, feature, water, loot or tree fallback. */
final class StockBoneMeal {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int MEAL=StockItemData.id("minecraft:bone_meal");
    private static final Set<String> DIRECT=Set.of("wheat","potatoes","carrots","beetroots","torchflower_crop",
        "melon_stem","pumpkin_stem","sweet_berry_bush","cocoa","cave_vines","cave_vines_plant","pitcher_crop",
        "pink_petals","wildflowers","mangrove_leaves","mangrove_propagule","rooted_dirt","short_dry_grass",
        "shelf_mushroom","bamboo_sapling","short_grass","fern");
    private static final Set<String> VEGETATION=Set.of("coarse_dirt","dirt","farmland","grass_block","moss_block",
        "mud","muddy_mangrove_roots","mycelium","pale_moss_block","podzol","rooted_dirt");
    interface Level {
        int get(BlockPos pos);
        int light(BlockPos pos);
        boolean height(BlockPos pos);
        boolean writable(BlockPos pos,int state)throws IOException;
        boolean put(BlockPos pos,int state,int flags)throws IOException;
    }
    static boolean candidate(Stack stack){return stack!=null&&stack.item()==MEAL&&stack.count()>0&&stack.count()<=64&&stack.patch().isEmpty();}
    static boolean handles(int from){return DIRECT.contains(kind(from));}
    private static String kind(int s){return s<0||s>=R.blockStates().size()?"":R.blockName(R.blockType(s)).substring(10);}
    static int state(String text){return BlockStateSyntax.parse(R,text,false).state();}
    private static int start(String text,String key){
        int i=text.indexOf("["+key+"=");
        if(i<0)i=text.indexOf(","+key+"=");
        if(i<0)throw new IllegalStateException("missing "+key+" on "+text);
        return i+key.length()+2;
    }
    private static int end(String text,int start){int i=text.indexOf(',',start);return i<0?text.length()-1:i;}
    private static String prop(int s,String key){
        String text=R.commandText(s);int start=start(text,key);return text.substring(start,end(text,start));
    }
    private static int change(int s,String key,Object value){
        String text=R.commandText(s);int start=start(text,key);
        return state(text.substring(0,start)+value+text.substring(end(text,start)));
    }
    private static boolean air(int id){String k=kind(id);return k.equals("air")||k.equals("cave_air")||k.equals("void_air");}
    private static boolean write(Level l,BlockPos p,int s,int flags)throws IOException{
        return l.writable(p,s)&&(s==l.get(p)||l.put(p,s,flags));
    }
    static boolean grow(Level level,BlockPos p,int s,RandomGenerator random)throws IOException{
        if(!handles(s)||s!=level.get(p)||!level.writable(p,s))return false;
        String kind=kind(s);var above=p.offset(0,1,0);var below=p.offset(0,-1,0);
        switch(kind){
            case "wheat","potatoes","carrots","beetroots","torchflower_crop" -> {
                int age=Integer.parseInt(prop(s,"age"));
                int max=switch(kind){case "beetroots"->3;case "torchflower_crop"->2;default->7;};
                if(age>=max)return false;
                int add=kind.equals("torchflower_crop")?1:2+random.nextInt(4);
                if(kind.equals("beetroots"))add/=3;
                int grown=Math.min(max,age+add);
                return write(level,p,kind.equals("torchflower_crop")&&grown==2?state("torchflower"):change(s,"age",grown),2);
            }
            case "melon_stem","pumpkin_stem" -> {
                int age=Integer.parseInt(prop(s,"age"));if(age==7)return false;
                // Do not consume the level stream or fabricate air across an unheld seam.
                if(age+5>=7)for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)for(int y=-1;y<=0;y++)
                    if(level.get(p.offset(x,y,z))<0)return false;
                int grown=Math.min(7,age+2+random.nextInt(4)),next=change(s,"age",grown);
                if(!write(level,p,next,2))return false;
                if(grown==7){
                    // Native runs the random tick only after the real age-7 edit (including light and notices).
                    var edits=VanillaStemTick.tick(next,new calcite.world.BlockPos(p.x(),p.y(),p.z()),
                        q->level.get(new BlockPos(q.x(),q.y(),q.z())),()->level.light(p),random);
                    for(var edit:edits){
                        var q=edit.pos();if(!write(level,new BlockPos(q.x(),q.y(),q.z()),edit.state(),edit.flags()))break;
                    }
                }
                return true;
            }
            case "sweet_berry_bush","cocoa","shelf_mushroom","mangrove_propagule" -> {
                if(kind.equals("mangrove_propagule")&&!prop(s,"hanging").equals("true"))return false;
                int max=switch(kind){case "sweet_berry_bush"->3;case "cocoa"->2;case "mangrove_propagule"->4;default->1;};
                int age=Integer.parseInt(prop(s,"age"));
                return age<max&&write(level,p,change(s,"age",age+1),2);
            }
            case "pink_petals","wildflowers" -> {
                int n=Integer.parseInt(prop(s,"flower_amount"));return n<4&&write(level,p,change(s,"flower_amount",n+1),2);
            }
            case "cave_vines","cave_vines_plant" -> {
                return prop(s,"berries").equals("false")&&write(level,p,change(s,"berries",true),2);
            }
            case "short_dry_grass" -> {return write(level,p,state("tall_dry_grass"),3);}
            case "bamboo_sapling" -> {return level.height(above)&&air(level.get(above))&&write(level,above,state("bamboo[leaves=small]"),3);}
            case "mangrove_leaves","rooted_dirt" -> {
                if(!level.height(below)||!air(level.get(below)))return false;
                return kind.equals("rooted_dirt")?write(level,below,state("hanging_roots"),3):
                    write(level,below,state("mangrove_propagule[hanging=true,age=0]"),2);
            }
            case "short_grass","fern" -> {
                if(!VEGETATION.contains(kind(level.get(below)))||!level.height(above)||!air(level.get(above)))return false;
                String plant=kind.equals("fern")?"large_fern":"tall_grass";int hi=state(plant+"[half=upper]");
                return level.writable(above,hi)&&write(level,p,state(plant+"[half=lower]"),2)&&write(level,above,hi,2);
            }
            case "pitcher_crop" -> {
                var low=prop(s,"half").equals("lower")?p:below;var high=low.offset(0,1,0);int lower=level.get(low);
                if(!kind(lower).equals("pitcher_crop")||!prop(lower,"half").equals("lower")||level.light(low)<8||!level.height(high))return false;
                int age=Integer.parseInt(prop(lower,"age"));if(age>=4)return false;
                int next=change(lower,"age",age+1);
                if(age<2)return write(level,low,next,2);
                int up=level.get(high);if(!air(up)&&!kind(up).equals("pitcher_crop"))return false;
                int upper=change(next,"half","upper");
                if(!level.writable(low,next)||!level.writable(high,upper))return false;
                return write(level,low,next,2)&&write(level,high,upper,3);
            }
            default -> {return false;}
        }
    }
    private StockBoneMeal(){}
}
