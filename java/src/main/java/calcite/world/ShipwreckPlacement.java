package calcite.world;

import calcite.wire.NbtCodec.ByteTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shipwreck templates, settled once on the beach or ocean floor, with their loot markers. */
final class ShipwreckPlacement {
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private record Marker(FeatureRegion.Pos pos,String table) {}
    private final StockStructureTemplates templates;
    private final FeatureFacts facts;
    private final FeatureRegion region;
    private final int cx,cz;

    ShipwreckPlacement(StockStructureTemplates templates,FeatureFacts facts,
                       FeatureRegion region,int cx,int cz) {
        this.templates=templates; this.facts=facts; this.region=region; this.cx=cx; this.cz=cz;
    }

    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        var data=new LinkedHashMap<String,Tag>(piece.extra());
        int x=integer(data,"TPX"),y=integer(data,"TPY"),z=integer(data,"TPZ");
        String name=string(data,"Template"),rotation=string(data,"Rot");
        int turn=-1;
        for(int i=0;i<TURNS.length;i++) if(TURNS[i].equals(rotation)) turn=i;
        if(turn<0||!name.startsWith("minecraft:shipwreck/")) throw new IllegalArgumentException("invalid shipwreck template");
        boolean beached=flag(data,"isBeached"),adjusted=flag(data,"height_adjusted");
        var old=piece.box();
        int spanX=old.maxX()-old.minX()+1,spanY=old.maxY()-old.minY()+1,spanZ=old.maxZ()-old.minZ()+1;
        int sizeX=(turn&1)==0?spanX:spanZ,sizeZ=(turn&1)==0?spanZ:spanX;
        if(!adjusted&&sizeX<=32&&spanY<=32) {
            int lowest=region.level().topExclusive(),sum=0;
            var kind=beached?WorldChunk.Heightmap.WORLD_SURFACE_WG:WorldChunk.Heightmap.OCEAN_FLOOR_WG;
            if(sizeX*sizeZ==0) sum=region.height(kind,x,z);
            else {
                for(int bz=z;bz<z+sizeZ;bz++) for(int bx=x;bx<x+sizeX;bx++) {
                    int h=region.height(kind,bx,bz);
                    sum+=h; lowest=Math.min(lowest,h);
                }
                sum/=sizeX*sizeZ;
            }
            y=beached?lowest-spanY/2-random.nextInt(3):sum;
            data.put("TPY",new IntTag(y)); data.put("height_adjusted",new ByteTag((byte)1));
        }
        var bounds=new StructureStarts.Box(old.minX(),y,old.minZ(),old.maxX(),y+spanY-1,old.maxZ());
        var template=templates.template(name);
        for(var entity:template.entityAnchors()) {
            int[] at=StructureStarts.transform(entity.x(),entity.z(),turn,4,15);
            if(inside(new FeatureRegion.Pos(x+at[0],y+entity.y(),z+at[1])))
                throw new UnsupportedOperationException("shipwreck template entities require handoff: "+name);
        }
        if(!template.palettes().isEmpty()) {
            int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
            var markers=new ArrayList<Marker>();
            var liquids=new StockTemplateFluids(region);
            var joins=new StockTemplateJoins(region,2);
            for(var block:template.placementPalette(palette,facts)) {
                int[] at=StructureStarts.transform(block.x(),block.z(),turn,4,15);
                var p=new FeatureRegion.Pos(x+at[0],y+block.y(),z+at[1]);
                if(!inside(p)) continue;
                String kind=FeatureFacts.block(block.state());
                if(kind.equals("minecraft:structure_block")) {
                    if(block.data()!=null&&block.data().children().get("mode") instanceof StringTag mode
                            &&mode.value().equals("DATA")
                            &&block.data().children().get("metadata") instanceof StringTag marker) {
                        String table=switch(marker.value()) {
                            case "map_chest" -> "minecraft:chests/shipwreck_map";
                            case "treasure_chest" -> "minecraft:chests/shipwreck_treasure";
                            case "supply_chest" -> "minecraft:chests/shipwreck_supply";
                            default -> null;
                        };
                        if(table!=null) markers.add(new Marker(p,table));
                    }
                    continue;
                }
                if(kind.equals("minecraft:air")) continue;
                if(kind.equals("minecraft:jigsaw")) throw new UnsupportedOperationException("shipwreck jigsaw marker");
                if(facts.blockEntity(block.state())&&!kind.equals("minecraft:chest"))
                    throw new UnsupportedOperationException("shipwreck block entity requires handoff: "+kind);
                int previous=region.state(p),state=StructureTemplatePlacement.rotate(block.state(),turn);
                // Native place_in_world removes the previous BE before the final state,
                // even when the chest is already the right block. This is an
                // observable remove/reinsert in the proto's native save map.
                if(block.data()!=null)region.set(p,SurfaceAssets.state("minecraft:barrier"),820);
                if(!region.set(p,state,2)) throw new UnsupportedOperationException("shipwreck write outside region");
                if(kind.equals("minecraft:chest"))region.templateEntity(p,state,block.data(),random);
                liquids.placed(p,state,previous);
                joins.placed(p);
            }
            liquids.refill();
            joins.finish();
            for(var marker:markers) {
                var chest=marker.pos().move(0,-1,0);
                if(region.blockEntity(chest,"minecraft:chest")) region.lootChest(chest,marker.table(),random.nextLong());
                else if(facts.blockEntity(region.state(chest)))
                    throw new UnsupportedOperationException("shipwreck loot marker targets unsupported container");
            }
        }
        return new StructureStarts.Piece(piece.id(),bounds,piece.direction(),piece.depth(),Map.copyOf(data));
    }

    private boolean inside(FeatureRegion.Pos p) {
        return (p.x()>>4)==cx&&(p.z()>>4)==cz&&p.y()>=region.level().minY()+1&&p.y()<region.level().topExclusive();
    }
    private static int integer(Map<String,Tag> data,String key) {
        if(data.get(key) instanceof IntTag value) return value.value();
        throw new IllegalArgumentException("missing shipwreck field "+key);
    }
    private static String string(Map<String,Tag> data,String key) {
        if(data.get(key) instanceof StringTag value) return value.value();
        throw new IllegalArgumentException("missing shipwreck field "+key);
    }
    private static boolean flag(Map<String,Tag> data,String key) {
        if(data.get(key) instanceof ByteTag value) return value.value()!=0;
        throw new IllegalArgumentException("missing shipwreck flag "+key);
    }
}
