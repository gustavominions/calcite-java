package calcite.world;

import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import java.util.ArrayList;
import java.util.Map;

/** Places igloo templates at the entrance height, with the snow cap and chest marker. */
final class IglooPlacement {
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final int AIR=SurfaceAssets.state("minecraft:air"),SNOW=SurfaceAssets.state("minecraft:snow_block");
    private final StockStructureTemplates templates;
    private final FeatureFacts facts;
    private final FeatureRegion region;
    private final int cx,cz;

    IglooPlacement(StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region,int cx,int cz) {
        this.templates=templates; this.facts=facts; this.region=region; this.cx=cx; this.cz=cz;
    }

    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        Map<String,calcite.wire.NbtCodec.Tag> data=piece.extra();
        int x=integer(data,"TPX"),baseY=integer(data,"TPY"),z=integer(data,"TPZ");
        String name=string(data,"Template"),rotation=string(data,"Rot");
        int turn=-1;
        for(int i=0;i<TURNS.length;i++) if(TURNS[i].equals(rotation)) turn=i;
        if(turn<0) throw new IllegalArgumentException("invalid igloo rotation "+rotation);
        int px,pz,ox,oz;
        switch(name) {
            case "minecraft:igloo/bottom" -> { px=3; pz=7; ox=0; oz=-2; }
            case "minecraft:igloo/middle" -> { px=1; pz=1; ox=2; oz=4; }
            case "minecraft:igloo/top" -> { px=3; pz=5; ox=0; oz=0; }
            default -> throw new UnsupportedOperationException("unknown igloo template "+name);
        }
        int[] entrance=StructureStarts.transform(3-ox,-oz,turn,px,pz);
        int height=region.height(WorldChunk.Heightmap.WORLD_SURFACE_WG,x+entrance[0],z+entrance[1]);
        int y=baseY+height-91;
        var old=piece.box();
        var bounds=new StructureStarts.Box(old.minX(),y,old.minZ(),old.maxX(),y+old.maxY()-old.minY(),old.maxZ());
        var template=templates.template(name);
        if(!template.palettes().isEmpty()) {
            int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
            var markers=new ArrayList<FeatureRegion.Pos>();
            var joins=new StockTemplateJoins(region,2);
            for(var block:template.palettes().get(palette)) {
                int[] at=StructureStarts.transform(block.x(),block.z(),turn,px,pz);
                var p=new FeatureRegion.Pos(x+at[0],y+block.y(),z+at[1]);
                if(!inside(p)) continue;
                String kind=FeatureFacts.block(block.state());
                if(kind.equals("minecraft:structure_block")) {
                    if(block.data()!=null&&block.data().children().get("mode") instanceof StringTag mode
                            &&mode.value().equals("DATA")
                            &&block.data().children().get("metadata") instanceof StringTag marker
                            &&marker.value().equals("chest")) markers.add(p);
                    continue;
                }
                if(kind.equals("minecraft:jigsaw")) throw new UnsupportedOperationException("igloo jigsaw marker");
                int state=StructureTemplatePlacement.rotate(block.state(),turn);
                if(block.data()!=null)region.set(p,SurfaceAssets.state("minecraft:barrier"),820);
                if(!region.set(p,state,2)) throw new UnsupportedOperationException("igloo write outside region");
                if(facts.blockEntity(state))region.templateEntity(p,state,block.data(),random);
                joins.placed(p);
            }
            joins.finish();
            for(var p:markers) {
                region.set(p,AIR,3);
                var chest=p.move(0,-1,0);
                if(region.blockEntity(chest,"minecraft:chest"))
                    region.lootChest(chest,"minecraft:chests/igloo_chest",random.nextLong());
            }
        }
        for(var entity:template.entityAnchors()) {
            int[] at=StructureStarts.transform(entity.x(),entity.z(),turn,px,pz);
            if(inside(new FeatureRegion.Pos(x+at[0],y+entity.y(),z+at[1]))) {
                int[] origin=StructureStarts.transform(0,0,turn,px,pz);
                if(name.equals("minecraft:igloo/bottom"))
                    StockTemplateEntities.placeLoadedIgloo(entity,region,x+origin[0],y,z+origin[1],turn);
                else StockTemplateEntities.place(entity,region,x+origin[0],y,z+origin[1],turn,false);
            }
        }
        if(name.equals("minecraft:igloo/top")) {
            int[] cap=StructureStarts.transform(3,5,turn,px,pz);
            var p=new FeatureRegion.Pos(x+cap[0],y,z+cap[1]);
            int below=region.state(p.move(0,-1,0));
            if(!ChunkProperties.vanilla26_4_1().air(below)&&!FeatureFacts.block(below).equals("minecraft:ladder")) {
                if(!region.canWrite(p)||!region.set(p,SNOW,3))
                    throw new UnsupportedOperationException("igloo snow cap outside region");
            }
        }
        return new StructureStarts.Piece(piece.id(),bounds,piece.direction(),piece.depth(),data);
    }

    private boolean inside(FeatureRegion.Pos p) {
        return (p.x()>>4)==cx&&(p.z()>>4)==cz&&p.y()>=region.level().minY()+1&&p.y()<region.level().topExclusive();
    }
    private static int integer(Map<String,calcite.wire.NbtCodec.Tag> data,String key) {
        if(data.get(key) instanceof IntTag value) return value.value();
        throw new IllegalArgumentException("missing igloo field "+key);
    }
    private static String string(Map<String,calcite.wire.NbtCodec.Tag> data,String key) {
        if(data.get(key) instanceof StringTag value) return value.value();
        throw new IllegalArgumentException("missing igloo field "+key);
    }
}
