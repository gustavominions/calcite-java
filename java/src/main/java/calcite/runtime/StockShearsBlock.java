package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.PlayerBlockUse.Face;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.VanillaPlantHeadTick;
import calcite.world.VanillaWorldRegistries;
import java.util.*;
import java.util.function.ToIntFunction;
import java.util.random.RandomGenerator;

/** Native ordinary stock ShearsItem.useOn and PumpkinBlock.useItemOn. */
final class StockShearsBlock {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int SHEARS=StockItemData.id("minecraft:shears"),PUMPKIN=R.blockTypeId("minecraft:pumpkin"),CARVED=R.blockTypeId("minecraft:carved_pumpkin"),LANTERN=R.blockTypeId("minecraft:jack_o_lantern");
    static final String TABLE="minecraft:carve/pumpkin";
    static boolean candidate(Stack tool){return tool!=null&&tool.item()==SHEARS;}
    static boolean validTool(Stack tool,Mode mode){
        return candidate(tool)&&tool.count()==1&&(mode==Mode.SURVIVAL||mode==Mode.CREATIVE)&&
                tool.patch().stream().noneMatch(c->c.component()!=Component.DAMAGE||c.value()==null)&&
                ITEMS.effective(tool,Component.MAX_DAMAGE) instanceof NumberValue max&&
                ITEMS.effective(tool,Component.DAMAGE) instanceof NumberValue damage&&damage.value()>=0&&damage.value()<max.value()&&
                (mode==Mode.CREATIVE||damage.value()<max.value()-1);
    }
    static int grown(int before){
        var cell=VanillaPlantHeadTick.cell(before);return cell==null||!cell.head()||cell.age()==25?-1:VanillaPlantHeadTick.head(cell,25);
    }
    static boolean pumpkin(int state){return state>=0&&state<R.blockStates().size()&&R.blockType(state)==PUMPKIN;}
    static boolean carved(int state){return state>=0&&state<R.blockStates().size()&&R.blockType(state)==CARVED;}
    static boolean cropValid(int before,int after){return grown(before)>=0&&grown(before)==after;}
    static boolean carveValid(int before,int after){return pumpkin(before)&&carved(after);}
    /** Native horizontal Direction.fromYRot, opposite only for vertical hit. */
    static Face toward(Face face,float yaw){
        if(face!=Face.UP&&face!=Face.DOWN)return face;
        int d=((int)Math.floor((double)yaw/90.0+.5))&3;
        return switch(d){case 0->Face.NORTH;case 1->Face.EAST;case 2->Face.SOUTH;default->Face.WEST;};
    }
    static int carved(Face toward){
        if(toward==Face.DOWN||toward==Face.UP)throw new IllegalArgumentException("horizontal pumpkin face required");
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:carved_pumpkin"),"properties",
                new CompoundTag(Map.of("facing",new StringTag(toward.name().toLowerCase(Locale.ROOT)))))));
    }
    static Stack seeds(){return new Stack(StockItemData.id("minecraft:pumpkin_seeds"),4,List.of());}
    static boolean verifiedLoot(Map<String,Object> documents){
        Object raw=documents.get("carve/pumpkin");
        if(!(raw instanceof Map<?,?> m)||m.size()!=3||!"minecraft:block_interact".equals(m.get("type"))||!TABLE.equals(m.get("random_sequence"))||
                !(m.get("pools") instanceof List<?> ps)||ps.size()!=1||!(ps.getFirst() instanceof Map<?,?> p)||p.size()!=2||!integer(p.get("rolls"),1)||
                !(p.get("entries") instanceof List<?> es)||es.size()!=1||!(es.getFirst() instanceof Map<?,?> e)||e.size()!=3||
                !"minecraft:item".equals(e.get("type"))||!"minecraft:pumpkin_seeds".equals(e.get("name"))||
                !(e.get("modifier") instanceof Map<?,?> f)||f.size()!=2||!"minecraft:set_count".equals(f.get("type")))return false;
        return integer(f.get("count"),4);
    }
    private static boolean integer(Object raw,int expected){return raw instanceof calcite.data.JsonReader.NumberToken t?t.text().equals(Integer.toString(expected)):raw instanceof Number n&&n.doubleValue()==expected;}
    record Drop(Vec3 position,Vec3 velocity){}
    static Drop spill(BlockPos pos,Face toward,RandomGenerator random){
        var beside=toward.neighbor(pos);double sx=beside.x()-pos.x(),sz=beside.z()-pos.z();
        double vx=.05*sx+random.nextDouble()*.02,vz=.05*sz+random.nextDouble()*.02;
        return new Drop(new Vec3(pos.x()+.5+sx*.65,pos.y()+.1,pos.z()+.5+sz*.65),new Vec3(vx,.05,vz));
    }

    // Native CarvedPumpkinBlock.onPlace searches rotated snow/iron/copper
    // patterns including other existing carved pumpkins within its search.
    // This owner proves a held no-golem case, never constructs a golem.
    private static final byte OTHER=0,AIR=1,HEAD=2,SNOW=3,IRON=4,COPPER=5;
    private static final byte[] TYPE=types();
    private static byte[] types(){
        byte[] out=new byte[R.blockTypeCount()];
        for(String n:List.of("air","cave_air","void_air"))out[R.blockTypeId("minecraft:"+n)]=AIR;
        out[CARVED]=HEAD;out[LANTERN]=HEAD;
        out[R.blockTypeId("minecraft:snow_block")]=SNOW;out[R.blockTypeId("minecraft:iron_block")]=IRON;
        for(String n:List.of("copper_block","exposed_copper","weathered_copper","oxidized_copper","waxed_copper_block","waxed_exposed_copper","waxed_weathered_copper","waxed_oxidized_copper"))out[R.blockTypeId("minecraft:"+n)]=COPPER;
        return out;
    }
    private static final int[][] DIRECTIONS={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static final int SIDE=7;
    private static int index(int x,int y,int z){return ((z+2)*SIDE+(y+2))*SIDE+(x+2);}
    private static final int[][] PATTERNS=patterns();
    private static int[][] patterns(){
        var patterns=new ArrayList<int[]>();var unique=new HashSet<String>();
        for(int kind=0;kind<3;kind++){
            int reach=kind==2?2:3,width=kind==1?3:1,height=kind==2?2:3;
            for(int z=0;z<reach;z++)for(int y=0;y<reach;y++)for(int x=0;x<reach;x++)for(int f=0;f<6;f++)for(int u=0;u<6;u++){
                if(u==f||u==(f^1))continue;var forward=DIRECTIONS[f];var up=DIRECTIONS[u];
                int rx=forward[1]*up[2]-forward[2]*up[1],ry=forward[2]*up[0]-forward[0]*up[2],rz=forward[0]*up[1]-forward[1]*up[0];
                int[] p=new int[width*height];int i=0;
                for(int right=0;right<width;right++)for(int down=0;down<height;down++){
                    int want=kind==1?(down==0&&right==1?HEAD:down==1||right==1?IRON:AIR):down==0?HEAD:kind==0?SNOW:COPPER;
                    int at=index(x-up[0]*down+rx*right,y-up[1]*down+ry*right,z-up[2]*down+rz*right);
                    p[i++]=(at<<3)|want;
                }
                // Native order isn't needed to prove *none* can match;
                // canonicalizing duplicate orientation predicates avoids repeated checks.
                Arrays.sort(p);if(unique.add(Arrays.toString(p)))patterns.add(p);
            }
        }
        return patterns.toArray(int[][]::new);
    }
    static boolean noGolem(BlockPos at,ToIntFunction<BlockPos> read){
        byte[] cells=new byte[SIDE*SIDE*SIDE];boolean hasMaterial=false;
        for(int z=-2;z<=4;z++)for(int y=-2;y<=4;y++)for(int x=-2;x<=4;x++){
            int s=read.applyAsInt(at.offset(x,y,z));if(s<0||s>=R.blockStates().size())return false;
            byte type=x==0&&y==0&&z==0?HEAD:TYPE[R.blockType(s)];cells[index(x,y,z)]=type;if(type>=SNOW)hasMaterial=true;
        }
        if(!hasMaterial)return true;
        for(int[] pattern:PATTERNS){boolean matches=true;for(int key:pattern)if(cells[key>>3]!=(key&7)){matches=false;break;}if(matches)return false;}
        return true;
    }
    private StockShearsBlock(){}
}
