package calcite.world;

import java.util.*;

/** D2619 stock GridLayout/give_corners CPU reference. No GPU device, helper,
 * executable program or externally supplied data is admitted. Native words
 * are grid-major, Z/X/Y; the Java volume result remains X/Z/Y. */
final class NativeTerrainCorners {
    record Binding(int node,int source,int slot,int xz,int ys){}
    record Layout(int chunkX,int chunkZ,int low,int height,int xz,int ys,int across,int up,int floorY,
                  List<Binding> grids){
        Layout{grids=List.copyOf(grids);}
        int points(){return across*across*up;}
        int words(){return points()*grids.size();}
        int index(int grid,int ix,int iy,int iz){
            Objects.checkIndex(grid,grids.size());Objects.checkIndex(ix,across);
            Objects.checkIndex(iy,up);Objects.checkIndex(iz,across);
            return grid*points()+(iz*across+ix)*up+iy;
        }
    }
    @FunctionalInterface interface Source{float at(int source,int x,int y,int z);}
    private final Object owner;
    private final Layout layout;
    private final int[] words,gridForSlot;
    private NativeTerrainCorners(Object owner,Layout layout,int[] words,int[] gridForSlot){
        this.owner=owner;this.layout=layout;this.words=words;this.gridForSlot=gridForSlot;
    }
    /** The selected compiler's local grid order; Java global node ids
     * can differ where another preset compiled shared caves earlier. */
    static NativeTerrainCorners capture(Object owner,List<Binding> input,int slots,int cx,int cz,int low,int height,Source source){
        // Native whole chunk, same cell size, bounded signed coordinates.
        if(input.isEmpty()||height<=0||height>4096||Math.abs((long)cx)>1875000||Math.abs((long)cz)>1875000
                ||low< -4096||(long)low+height>4096)
            throw new IllegalArgumentException("unsupported stock corner extent");
        var grids=List.copyOf(input);
        int xz=grids.getFirst().xz,ys=grids.getFirst().ys;
        if(xz<=1||16%xz!=0||ys<=0)throw new IllegalArgumentException("unsupported stock interpolation cell");
        int top=Math.addExact(low,height-1);
        int floorY=Math.floorDiv(low,ys)*ys;
        int up=Math.floorDiv(top,ys)-Math.floorDiv(low,ys)+1+(Math.floorMod(top,ys)==0?0:1);
        int across=16/xz+1;
        var layout=new Layout(cx,cz,low,height,xz,ys,across,up,floorY,grids);
        if((long)across*across*up*grids.size()>StockCornerGrid.LIMIT)
            throw new IllegalArgumentException("stock corner word budget exceeded");
        var words=new int[layout.words()];
        var gridForSlot=new int[slots];Arrays.fill(gridForSlot,-1);var seenNodes=new HashSet<Integer>();
        for(int i=0;i<grids.size();i++){
            var g=grids.get(i);
            if(g.xz!=xz||g.ys!=ys||g.node<0||!seenNodes.add(g.node)||g.slot<0||g.slot>=slots||gridForSlot[g.slot]>=0)
                throw new IllegalArgumentException("inconsistent stock interpolation bindings");
            gridForSlot[g.slot]=i;
            for(int z=0;z<across;z++)for(int x=0;x<across;x++)for(int y=0;y<up;y++){
                float value=source.at(g.source,cx*16+x*xz,floorY+y*ys,cz*16+z*xz);
                if(!Float.isFinite(value))throw new IllegalArgumentException("non-finite stock corner reference");
                words[layout.index(i,x,y,z)]=Float.floatToRawIntBits(value);
            }
        }
        return new NativeTerrainCorners(Objects.requireNonNull(owner),layout,words,gridForSlot);
    }
    Layout layout(){return layout;}
    int[] nativeWords(){return words.clone();}
    void verify(Object owner,TerrainNoise.Volume box){
        if(this.owner!=owner||box.width()!=16||box.depth()!=16||box.stepX()!=1||box.stepY()!=1||box.stepZ()!=1
                ||box.x()!=layout.chunkX*16||box.z()!=layout.chunkZ*16||box.y()<layout.low
                ||(long)box.y()+box.height()>(long)layout.low+layout.height)
            throw new IllegalArgumentException("foreign or out-of-cut stock corners");
    }
    /** Copy a native receipt into the existing CPU interpolation grid, with
     * X/Z/Y destination order and exact source f32 bit patterns. */
    void preload(int slot,int sx,int sy,int sz,int bx,int by,int bz,int nx,int ny,int nz,float[] values){
        if(slot<0||slot>=gridForSlot.length||gridForSlot[slot]<0||sx!=layout.xz||sz!=layout.xz||sy!=layout.ys)
            throw new IllegalArgumentException("stock corner binding differs");
        int dx=bx-layout.chunkX*16,dy=by-layout.floorY,dz=bz-layout.chunkZ*16;
        if(dx%sx!=0||dy%sy!=0||dz%sz!=0)throw new IllegalArgumentException("unaligned stock corner request");
        int ix=dx/sx,iy=dy/sy,iz=dz/sz;
        if(ix<0||iy<0||iz<0||ix+nx>layout.across||iy+ny>layout.up||iz+nz>layout.across)
            throw new IllegalArgumentException("stock corner grid outside receipt");
        int grid=gridForSlot[slot],at=0;
        for(int x=0;x<nx;x++)for(int z=0;z<nz;z++)for(int y=0;y<ny;y++)
            values[at++]=Float.intBitsToFloat(words[layout.index(grid,ix+x,iy+y,iz+z)]);
    }
}
