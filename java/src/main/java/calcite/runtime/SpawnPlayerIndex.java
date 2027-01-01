package calcite.runtime;

import calcite.game.Vec3;
import calcite.world.ChunkPos;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/** Tick-local natural spawn player grid and exact tracked chunk stamp. */
final class SpawnPlayerIndex {
    private static final double FAR=128.0, FAR_SQ=FAR*FAR, NEAR_SQ=24*24;
    private final List<Vec3> players;
    private final Cells<Players> grid;

    SpawnPlayerIndex(List<Vec3> players){
        this.players=players;
        boolean valid=players.size()>8;
        if(valid)for(var p:players)if(!gridCoord(p.x())||!gridCoord(p.z())||!gridCoord(p.y())){valid=false;break;}
        if(!valid){grid=null;return;}
        grid=new Cells<>(players.size());
        for(int i=0;i<players.size();i++){
            var p=players.get(i);
            grid.cell(cell(p.x()),cell(p.z()),Players::new).add(i);
        }
    }

    private static boolean gridCoord(double p){return p>=-1e9&&p<=1e9;}
    private static int cell(double p){return (int)Math.floor(p)>>7;}
    private static int low(double p){return cell(Math.nextDown(p-FAR));}
    private static int high(double p){return cell(Math.nextUp(p+FAR));}
    private boolean usable(double x,double z){return grid!=null&&gridCoord(x)&&gridCoord(z);}
    private static double horizontal(Vec3 p,double x,double z){
        double dx=p.x()-x,dz=p.z()-z;return dx*dx+dz*dz;
    }

    enum SpawnBand { BLOCKED, WITHIN, FAR }

    boolean canSpawn(Vec3 at){return spawnBand(at)==SpawnBand.WITHIN;}

    // Native nearest_player_dist rejects only the 24-block exclusion (or
    // no player). The 128-block check belongs to the selected entity type.
    SpawnBand spawnBand(Vec3 at){
        double x=at.x(),y=at.y(),z=at.z();
        if(!usable(x,z)||!gridCoord(y)){
            double nearest=Double.POSITIVE_INFINITY;
            for(var p:players)nearest=Math.min(nearest,NaturalMobDistance.squared(p,x,y,z));
            if(!Double.isFinite(nearest)||nearest<=NEAR_SQ)return SpawnBand.BLOCKED;
            return nearest<=FAR_SQ?SpawnBand.WITHIN:SpawnBand.FAR;
        }
        boolean inRange=false;
        int x0=low(x),x1=high(x),z0=low(z),z1=high(z);
        for(int cx=x0;cx<=x1;cx++)for(int cz=z0;cz<=z1;cz++){
            var group=grid.get(cx,cz);
            if(group==null)continue;
            for(int n=0;n<group.size;n++){
                double d=NaturalMobDistance.squared(players.get(group.ids[n]),x,y,z);
                if(d<=NEAR_SQ)return SpawnBand.BLOCKED;
                if(d<=FAR_SQ)inRange=true;
            }
        }
        // A grid is built only for nonempty finite player coordinates: all
        // remaining players are beyond its queried horizontal 128-block box.
        return inRange?SpawnBand.WITHIN:SpawnBand.FAR;
    }

    boolean nearChunk(ChunkPos pos){return allowed(pos,null,0);}

    int size(){return players.size();}
    /** Private proposal facts. The player roster and grid are immutable throughout a turn. */
    int[] matchingPlayers(ChunkPos pos){
        double x=pos.x()*16+8,z=pos.z()*16+8;
        int[] matching=new int[players.size()];int n=0;
        if(!usable(x,z)){
            for(int i=0;i<players.size();i++)if(horizontal(players.get(i),x,z)<FAR_SQ)matching[n++]=i;
        }else{
            for(int cx=low(x);cx<=high(x);cx++)for(int cz=low(z);cz<=high(z);cz++){
                var group=grid.get(cx,cz);if(group==null)continue;
                for(int j=0;j<group.size;j++){
                    int i=group.ids[j];if(horizontal(players.get(i),x,z)<FAR_SQ)matching[n++]=i;
                }
            }
        }
        return Arrays.copyOf(matching,n);
    }

    /** Native compute_chunk_local_mask: combine only under-cap bits of
     * players strictly within the chunk-center horizontal sphere.
     * The ordinary uncached path does not allocate a membership array. */
    int localEligibleMask(ChunkPos pos,int[] playerMasks,int target){
        if(target==0)return 0;
        double x=pos.x()*16+8,z=pos.z()*16+8;
        int mask=0;
        if(!usable(x,z)){
            for(int i=0;i<players.size();i++){
                int bits=playerMasks[i];
                if((bits&~mask)!=0&&horizontal(players.get(i),x,z)<FAR_SQ){
                    mask|=bits;if(mask==target)return mask;
                }
            }
        }else{
            for(int cx=low(x);cx<=high(x);cx++)for(int cz=low(z);cz<=high(z);cz++){
                var group=grid.get(cx,cz);if(group==null)continue;
                for(int n=0;n<group.size;n++){
                    int i=group.ids[n],bits=playerMasks[i];
                    if((bits&~mask)!=0&&horizontal(players.get(i),x,z)<FAR_SQ){
                        mask|=bits;if(mask==target)return mask;
                    }
                }
            }
        }
        return mask;
    }

    boolean allowed(ChunkPos pos,int[] counts,int cap){
        double x=pos.x()*16+8,z=pos.z()*16+8;
        if(!usable(x,z)){
            for(int i=0;i<players.size();i++)
                if((counts==null||counts[i]<cap)&&horizontal(players.get(i),x,z)<FAR_SQ)return true;
            return false;
        }
        int x0=low(x),x1=high(x),z0=low(z),z1=high(z);
        for(int cx=x0;cx<=x1;cx++)for(int cz=z0;cz<=z1;cz++){
            var group=grid.get(cx,cz);
            if(group==null)continue;
            for(int n=0;n<group.size;n++){
                int i=group.ids[n];
                if((counts==null||counts[i]<cap)&&horizontal(players.get(i),x,z)<FAR_SQ)return true;
            }
        }
        return false;
    }

    void charge(int[] counts,ChunkPos pos){
        double x=pos.x()*16+8,z=pos.z()*16+8;
        if(!usable(x,z)){
            for(int i=0;i<players.size();i++)if(horizontal(players.get(i),x,z)<FAR_SQ)counts[i]++;
            return;
        }
        int x0=low(x),x1=high(x),z0=low(z),z1=high(z);
        for(int cx=x0;cx<=x1;cx++)for(int cz=z0;cz<=z1;cz++){
            var group=grid.get(cx,cz);
            if(group==null)continue;
            for(int n=0;n<group.size;n++){
                int i=group.ids[n];
                if(horizontal(players.get(i),x,z)<FAR_SQ)counts[i]++;
            }
        }
    }

    /** Exactly the union of the 17×17 chunk squares counted by the live owner. */
    Tracked tracked(){
        var stamp=new Tracked(players.size());
        for(var p:players)stamp.add(ChunkPos.containing(p.x(),p.z()));
        return stamp;
    }

    static final class Tracked {
        private final Cells<long[]> squares;
        private int size;
        Tracked(int players){squares=new Cells<>((long)players*4);}
        void add(ChunkPos center){
            int x0=center.x()-8,z0=center.z()-8,x1=center.x()+8,z1=center.z()+8;
            for(int cx=x0>>4;cx<=x1>>4;cx++)for(int cz=z0>>4;cz<=z1>>4;cz++){
                int fromX=Math.max(0,x0-(cx<<4)),toX=Math.min(15,x1-(cx<<4));
                int fromZ=Math.max(0,z0-(cz<<4)),toZ=Math.min(15,z1-(cz<<4));
                long row=((1L<<(toX-fromX+1))-1)<<fromX;
                var words=squares.cell(cx,cz,()->new long[4]);
                for(int z=fromZ;z<=toZ;z++){
                    long mask=row<<((z&3)<<4);
                    int word=z>>2;
                    size+=Long.bitCount(mask&~words[word]);
                    words[word]|=mask;
                }
            }
        }
        int size(){return size;}
        boolean contains(ChunkPos p){
            var words=squares.get(p.x()>>4,p.z()>>4);
            if(words==null)return false;
            int x=p.x()&15,z=p.z()&15;
            return (words[z>>2]&(1L<<(((z&3)<<4)|x)))!=0;
        }
    }

    private static final class Players {
        int[] ids=new int[2];
        int size;
        void add(int i){
            if(size==ids.length)ids=Arrays.copyOf(ids,size*2);
            ids[size++]=i;
        }
    }

    private static final class Cells<T> {
        private long[] keys;
        private Object[] rows;
        private int size;
        Cells(long expected){
            int n=16;
            while(expected*3>=n*2L&&n<(1<<20))n*=2;
            keys=new long[n];rows=new Object[n];
        }
        private static long key(int x,int z){return (x&0xffffffffL)|((long)z<<32);}
        private int slot(long key){
            long h=key;
            h=(h^(h>>>30))*0xbf58476d1ce4e5b9L;
            h=(h^(h>>>27))*0x94d049bb133111ebL;
            int mask=rows.length-1,i=(int)(h^(h>>>31))&mask;
            while(rows[i]!=null&&keys[i]!=key)i=(i+1)&mask;
            return i;
        }
        @SuppressWarnings("unchecked")
        T get(int x,int z){return (T)rows[slot(key(x,z))];}
        @SuppressWarnings("unchecked")
        T cell(int x,int z,Supplier<T> create){
            long key=key(x,z);int i=slot(key);
            if(rows[i]!=null)return (T)rows[i];
            if(size*3>=rows.length*2){grow();i=slot(key);}
            var row=create.get();keys[i]=key;rows[i]=row;size++;
            return row;
        }
        private void grow(){
            var previous=rows;var oldKeys=keys;
            keys=new long[previous.length*2];rows=new Object[keys.length];
            for(int i=0;i<previous.length;i++)if(previous[i]!=null){
                int slot=slot(oldKeys[i]);keys[slot]=oldKeys[i];rows[slot]=previous[i];
            }
        }
    }
}
