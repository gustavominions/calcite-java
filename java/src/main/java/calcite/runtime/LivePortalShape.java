package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.world.BlockStateSyntax;
import calcite.world.ChunkPos;
import calcite.world.ChunkProperties;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;

/** Native NetherPortalBlock.updateShape of an already-held ordinary stock
 * portal cell. No creation, portal search/travel, or entity owner here. */
final class LivePortalShape {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int X=state("nether_portal[axis=x]"),Z=state("nether_portal[axis=z]"),
            FRAME=state("obsidian"),VOID_AIR=state("void_air");
    private static final int FIRE=R.blockTypeId("minecraft:fire"),SOUL_FIRE=R.blockTypeId("minecraft:soul_fire");
    private static final int MAX_WIDTH=21,MAX_HEIGHT=21,MIN_WIDTH=2,MIN_HEIGHT=3;
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    LivePortalShape(TicketedStockLevel level,LivePlayWorld world){this.level=level;this.world=world;}
    private static int state(String name){return BlockStateSyntax.parse(R,name,false).state();}
    static boolean handles(int state){return state==X||state==Z;}
    interface Reader {int state(int x,int y,int z);}
    private static final class Unknown extends RuntimeException{
        Unknown(){super(null,null,false,false);}
    }
    private static final Unknown UNKNOWN=new Unknown();
    private static int read(Reader r,int x,int y,int z){
        int s=r.state(x,y,z);
        if(s<0||s>=R.blockStates().size())throw UNKNOWN;
        return s;
    }
    private static boolean empty(int s){
        if(ChunkProperties.vanilla26_4_1().air(s)||handles(s))return true;
        int type=R.blockType(s);return type==FIRE||type==SOUL_FIRE;
    }
    private static boolean validate(int state,Direction d,int neighbor){
        boolean across=d!=Direction.UP&&d!=Direction.DOWN&&(d==Direction.WEST||d==Direction.EAST)!=(state==X);
        return handles(state)&&!across&&!handles(neighbor);
    }
    /** -1 unknown, never a proved broken frame. */
    static int updated(int state,BlockPos p,Direction d,int neighbor,int minY,Reader r){
        if(!validate(state,d,neighbor))return state;
        if(neighbor<0)return -1;
        try{return complete(p,state==X,minY,r)?state:0;}
        catch(Unknown unavailable){return -1;}
    }
    private static boolean complete(BlockPos p,boolean alongX,int minY,Reader r){
        // Native chooses WEST as right along X, SOUTH otherwise.
        int dx=alongX?-1:0,dz=alongX?0:1;
        int x=p.x(),y=p.y(),z=p.z(),bottom=Math.max(minY,y-21);
        while(y>bottom&&empty(read(r,x,y-1,z)))y--;
        int left=edge(r,x,y,z,-dx,-dz)-1;
        if(left<0)return false;
        x-=dx*left;z-=dz*left;
        int width=edge(r,x,y,z,dx,dz);
        if(width<MIN_WIDTH||width>MAX_WIDTH)return false;
        int blocks=0,height=0;
        rows: for(;height<MAX_HEIGHT;height++){
            int ty=y+height;
            if(read(r,x-dx,ty,z-dz)!=FRAME||read(r,x+dx*width,ty,z+dz*width)!=FRAME)break;
            for(int i=0;i<width;i++){
                int inside=read(r,x+dx*i,ty,z+dz*i);
                if(!empty(inside))break rows;
                if(handles(inside))blocks++;
            }
        }
        if(height<MIN_HEIGHT||height>MAX_HEIGHT)return false;
        for(int i=0;i<width;i++)if(read(r,x+dx*i,y+height,z+dz*i)!=FRAME)return false;
        return blocks==width*height;
    }
    private static int edge(Reader r,int x,int y,int z,int dx,int dz){
        for(int i=0;i<=MAX_WIDTH;i++){
            int tx=x+dx*i,tz=z+dz*i,state=read(r,tx,y,tz);
            if(!empty(state))return state==FRAME?i:0;
            if(read(r,tx,y-1,tz)!=FRAME)return 0;
        }
        return 0;
    }
    int updatedHeld(int state,BlockPos pos,Direction d,int neighbor)throws IOException{
        if(!validate(state,d,neighbor))return state;
        if(neighbor<0)return -1;
        var held=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(held.isEmpty())return -1;
        var column=held.orElseThrow().world();
        if(pos.y()<column.minY()||pos.y()>=column.maxYExclusive()
                ||column.block(pos.x()&15,pos.y(),pos.z()&15)!=state)return -1;
        return updated(state,pos,d,neighbor,column.minY(),(x,y,z)->{
            // Native BlockAccess.state outside height is void air. Missing
            // horizontal FULL data remains unknown, not a broken frame.
            if(y<column.minY()||y>=column.maxYExclusive())return VOID_AIR;
            return world.state(new BlockPos(x,y,z)).orElse(-1);
        });
    }
}
