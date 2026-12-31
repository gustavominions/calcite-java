package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.VanillaWorldRegistries;
import java.util.*;

/** Native plain RailState.place/connectTo, flat inert dry held stock cells.
 * No rail motion, signal, slope, water, removal or item placement owner. */
final class LivePlainRail {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int NS=0,EW=1,SE=6,SW=7,NW=8,NE=9,NONE=-1;
    private static final int NORTH=0,SOUTH=1,WEST=2,EAST=3;
    private static final int[] DX={0,0,-1,1},DZ={-1,1,0,0},OPPOSITE={SOUTH,NORTH,EAST,WEST};
    private static final int[][] CONNECTIONS={{NORTH,SOUTH},{WEST,EAST},null,null,null,null,
            {EAST,SOUTH},{WEST,SOUTH},{WEST,NORTH},{EAST,NORTH}};
    private static final int[] STATES=new int[10],SHAPE=new int[R.blockStates().size()];
    static {
        Arrays.fill(STATES,-1);Arrays.fill(SHAPE,-1);
        String[] names={"north_south","east_west",null,null,null,null,
                "south_east","south_west","north_west","north_east"};
        for(int i=0;i<names.length;i++)if(names[i]!=null){
            int s=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:rail"),
                    "properties",new CompoundTag(Map.of("shape",new StringTag(names[i]),"waterlogged",new StringTag("false"))))));
            STATES[i]=s;SHAPE[s]=i;
        }
    }
    private final LivePlayWorld world;
    LivePlainRail(LivePlayWorld world){this.world=world;}
    private static int shape(int state){return state<0||state>=SHAPE.length?NONE:SHAPE[state];}
    private static boolean rail(int state){return shape(state)!=NONE;}
    static boolean source(int before,int requested,int flags){
        return before==0&&rail(requested)&&(flags==2||flags==3);
    }
    private static int index(int x,int z){return Math.abs(x)>2||Math.abs(z)>2?-1:(z+2)*5+x+2;}
    private static int cell(int[] grid,int x,int z){int i=index(x,z);return i<0?-1:grid[i];}
    private static boolean hasConnection(int state,int toward){
        int s=shape(state);if(s<0)return false;
        for(int d:CONNECTIONS[s])if(d==toward)return true;
        return false;
    }
    /** Native removeSoftConnections makes only reciprocal rail endpoints
     * real. All vertical candidates are known non-rails in this scope. */
    private static int soft(int[] grid,int x,int z,int state){
        int retained=0;
        for(int d:CONNECTIONS[shape(state)]){
            int other=cell(grid,x+DX[d],z+DZ[d]);
            if(hasConnection(other,OPPOSITE[d]))retained|=1<<d;
        }
        return retained;
    }
    private static boolean canJoin(int mask,int direction){
        return (mask&(1<<direction))!=0||Integer.bitCount(mask)!=2;
    }
    /** Native place: axes, isolated corner, then unpowered junction order
     * NW/NE/SW/SE. No rising case because the held top shell contains air. */
    private static int placedShape(int mask,int current){
        boolean n=(mask&1)!=0,s=(mask&2)!=0,w=(mask&4)!=0,e=(mask&8)!=0;
        boolean ns=n||s,ew=w||e,se=s&&e,sw=s&&w,nw=n&&w,ne=n&&e;
        int selected=NONE;
        if(ns&&!ew)selected=NS;
        if(ew&&!ns)selected=EW;
        if(se&&!n&&!w)selected=SE;
        if(sw&&!n&&!e)selected=SW;
        if(nw&&!s&&!e)selected=NW;
        if(ne&&!s&&!w)selected=NE;
        if(selected==NONE){
            if(ns&&ew)selected=current;
            else if(ns)selected=NS;
            else if(ew)selected=EW;
            if(nw)selected=NW;if(ne)selected=NE;if(sw)selected=SW;if(se)selected=SE;
        }
        return selected==NONE?current:selected;
    }
    private static int connectedShape(int mask){
        boolean n=(mask&1)!=0,s=(mask&2)!=0,w=(mask&4)!=0,e=(mask&8)!=0;
        int next=NONE;
        if(n||s)next=NS;
        if(w||e)next=EW;
        if(s&&e&&!n&&!w)next=SE;
        if(s&&w&&!n&&!e)next=SW;
        if(n&&w&&!s&&!e)next=NW;
        if(n&&e&&!s&&!w)next=NE;
        return next==NONE?NS:next;
    }
    record Mutation(BlockPos pos,int before,int publicationBefore,int after,int flags){}
    record Plan(BlockPos root,List<Integer> before,List<Integer> after,List<Mutation> writes){
        Plan{before=List.copyOf(before);after=List.copyOf(after);writes=List.copyOf(writes);}
        int finalState(){return after.get(12);}
    }
    /** The native outer air-to-rail write precedes RailState.place. If the
     * rail's shape is rewritten, publish the nested root before its chosen
     * reciprocal endpoints. Otherwise publish the original root last. */
    static Plan projection(BlockPos root,int requested,int flags,List<Integer> snapshot){
        if(snapshot.size()!=25||!source(snapshot.get(12),requested,flags))return null;
        if(snapshot.stream().anyMatch(s->s!=0&&!rail(s)))return null;
        int[] grid=snapshot.stream().mapToInt(Integer::intValue).toArray();
        grid[12]=requested;
        int mask=0;
        for(int d=0;d<4;d++){
            int x=DX[d],z=DZ[d],s=cell(grid,x,z);
            if(rail(s)&&canJoin(soft(grid,x,z,s),OPPOSITE[d]))mask|=1<<d;
        }
        int selected=placedShape(mask,shape(requested)),laid=STATES[selected];
        grid[12]=laid;
        var writes=new ArrayList<Mutation>(3);
        if(laid!=requested)writes.add(new Mutation(root,0,requested,laid,3));
        for(int d:CONNECTIONS[selected]){
            int x=DX[d],z=DZ[d],i=index(x,z),s=grid[i];
            if(!rail(s))continue;
            int retained=soft(grid,x,z,s),toward=OPPOSITE[d];
            if(!canJoin(retained,toward))continue;
            int after=STATES[connectedShape(retained|(1<<toward))];
            if(after!=s){
                grid[i]=after;writes.add(new Mutation(root.offset(x,0,z),s,s,after,3));
            }
        }
        if(laid==requested)writes.add(new Mutation(root,0,0,laid,flags));
        return new Plan(root,snapshot,Arrays.stream(grid).boxed().toList(),writes);
    }
    /** The complete required flat 5x5 topology and its inert shell are
     * actual held cells, not unloaded fallback air. The stone floor is
     * rigid, its underside inert, the whole top free, and there are no
     * powered/signal/dynamic or block-entity neighbors. */
    Plan held(BlockPos root,int before,int requested,int flags){
        if(!source(before,requested,flags)||!world.stablePassiveSupport())return null;
        var grid=new ArrayList<Integer>(25);
        for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++){
            var p=root.offset(x,0,z);if(!p.chunk().equals(root.chunk()))return null;
            int s=world.state(p).orElse(-1);
            if(s!=0&&!rail(s)||world.blockEntity(p).isPresent())return null;
            for(int dy:new int[]{-2,-1,1}){
                var a=p.offset(0,dy,0);int neighbor=world.state(a).orElse(-1);
                if(neighbor!=(dy<0?STONE:0)||world.blockEntity(a).isPresent())return null;
            }
            grid.add(s);
        }
        return projection(root,requested,flags,grid);
    }
}
