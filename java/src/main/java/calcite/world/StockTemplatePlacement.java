package calcite.world;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import calcite.game.BlockPos;

/** Native plain fossil templates, from the single authenticated stock catalog.
 * No saved/generated path, custom palette, block NBT, or entity side effects. */
public final class StockTemplatePlacement {
    private StockTemplatePlacement(){}
    public static final Set<String> NAMES=names();
    private static Set<String> names(){
        var ids=new TreeSet<String>();
        for(String shape:List.of("skull","spine"))for(int i=1;i<=4;i++){
            ids.add("minecraft:fossil/"+shape+"_"+i);ids.add("minecraft:fossil/"+shape+"_"+i+"_coal");
        }
        for(int i=1;i<=14;i++)ids.add("minecraft:nether_fossils/fossil_"+i);
        return Collections.unmodifiableSet(ids);
    }
    // Every admitted state has no block entity, dynamic shape, fluid, scheduled action,
    // placement/removal/drop callback or neighborChanged effect in the stock owner.
    private static final Set<String> INERT=Set.of("minecraft:air","minecraft:cave_air","minecraft:void_air",
            "minecraft:stone","minecraft:cobblestone","minecraft:bedrock","minecraft:dirt",
            "minecraft:bone_block","minecraft:coal_ore","minecraft:netherrack");
    public static boolean inert(int state){return INERT.contains(FeatureFacts.block(state));}
    public record Cell(BlockPos position,int state){}
    public record Plan(BlockPos origin,int sizeX,int sizeZ,int minX,int minZ,int maxX,int maxZ,List<Cell> cells){
        public Plan{cells=List.copyOf(cells);}
    }
    public static Optional<Plan> plan(StockStructureTemplates templates,Path factsPath,String name,BlockPos at,
                                       int rotation,int mirror,float integrity,int seed)throws IOException{
        if(!NAMES.contains(name)||rotation<0||rotation>3||mirror<0||mirror>2||!Float.isFinite(integrity)
                ||integrity<0||integrity>1||(integrity<1&&seed==0))return Optional.empty();
        var t=templates.template(name);var facts=FeatureFacts.open(factsPath);
        if(t.entities()||t.palettes().isEmpty()||t.sizeX()<1||t.sizeY()<1||t.sizeZ()<1)return Optional.empty();
        var random=WorldgenRandom.legacy(integrity<1?seed:WorldgenRandom.positionSeed(at.x(),at.y(),at.z()));
        int palette=random.nextInt(t.palettes().size());
        var rows=t.placementPalette(palette,facts);
        if(rows.isEmpty()||rows.size()>512)return Optional.empty();
        var cells=new ArrayList<Cell>(rows.size());var distinct=new HashSet<BlockPos>();
        for(var row:rows){
            if(row.data()!=null||!inert(row.state()))return Optional.empty();
            if(integrity<1&&!(random.nextFloat()<=integrity))continue;
            BlockPos pos=transform(at,row.x(),row.y(),row.z(),rotation,mirror);
            if(!distinct.add(pos))return Optional.empty();
            cells.add(new Cell(pos,StockBlockTransforms.rotate(StockBlockTransforms.mirror(row.state(),mirror),rotation)));
        }
        BlockPos corner=transform(at,t.sizeX()-1,0,t.sizeZ()-1,rotation,mirror);
        // Transform opposite corner suffices for the orthogonal, origin-pivot box.
        return Optional.of(new Plan(at,t.sizeX(),t.sizeZ(),Math.min(at.x(),corner.x()),Math.min(at.z(),corner.z()),
                Math.max(at.x(),corner.x()),Math.max(at.z(),corner.z()),cells));
    }
    private static BlockPos transform(BlockPos at,int x,int y,int z,int r,int m){
        if(m==1)z=-z;else if(m==2)x=-x;
        int a=x,b=z;
        switch(r){case 1->{a=-z;b=x;}case 2->{a=-x;b=-z;}case 3->{a=z;b=-x;}default->{}}
        return new BlockPos(Math.addExact(at.x(),a),Math.addExact(at.y(),y),Math.addExact(at.z(),b));
    }
}
