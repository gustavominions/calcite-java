package calcite.world;

/** The actual six sealed raw terrain fill cuts' native early-corner
 * stack owner, counting only repeated permutation probes eliminated
 * within the admitted local volumes (never a time estimate). */
public final class NativeCellRectangleOwnerTest {
    private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),
            LAVA=SurfaceAssets.state("minecraft:lava"),STONE=SurfaceAssets.state("minecraft:stone");
    public static void main(String[] args){
        String[] presets={"amplified","overworld"};
        long[] seeds={2955148926496686386L,-7365753926806909212L};
        int[][][] cuts={{{0,0},{-1,-1},{-51,62}},{{0,0},{-1,-1},{-25,48}}};
        long before=0,after=0,octaves=0;
        for(int p=0;p<presets.length;p++){
            var fields=new TerrainDensity(presets[p],seeds[p]);
            for(var cut:cuts[p]){
                int bx=cut[0]<<4,bz=cut[1]<<4,low=-64;
                var aq=new TerrainAquifer(fields,seeds[p],63,AIR,WATER,LAVA,STONE,bx,low,bz,bx+15,319,bz+15);
                var context=fields.context();
                int high=fields.stockSkyTop(context,bx,bz,low,320,aq.skyAbove()),height=high-low;
                var raw=new float[(height+191)/192][];
                for(int i=0;i<raw.length;i++)raw[i]=new float[Math.min(192,height-i*192)*256];
                var rows=new int[height*16];
                if(fields.writeEarlyTiles(context,bx,low,bz,height,raw,rows,aq)==null)
                    throw new AssertionError("actual stock cut declined");
                var count=context.caveCellCounts();
                before+=count.columnRuns();after+=count.rectangleRuns();octaves+=count.groupedOctaves();
                System.out.printf("%s %d %d: %d grouped octaves, %d→%d live cell groups, %d avoided permutations%n",
                        presets[p],cut[0],cut[1],count.groupedOctaves(),count.columnRuns(),count.rectangleRuns(),
                        count.omittedPermutations());
            }
        }
        if(Boolean.getBoolean("calcite.referenceNativeCellRectangles")&&Boolean.getBoolean("calcite.countNativeCellRectangles")){
            if(octaves==0||before<=after||after==0)throw new AssertionError("no real cell sharing");
        }else if(before!=0||after!=0||octaves!=0)throw new AssertionError("unexpected cell sharing");
        System.out.printf("same six benchmark fills: %d grouped octaves, %d→%d live cell groups; %d fewer permutation probes%n",
                octaves,before,after,12*(before-after));
    }
}
