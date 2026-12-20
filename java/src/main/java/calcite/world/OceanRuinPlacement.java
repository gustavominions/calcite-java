package calcite.world;

import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Ocean ruin height adjustment, integrity, capped archaeology and data markers. */
final class OceanRuinPlacement {
    private static final String[] TURNS={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    // The pinned Block.hasDynamicShape block IDs, used by StructureTemplate's palette ordering.
    private static final Set<Integer> DYNAMIC=Set.of(199,745,746,747,748,749,750,751,752,753,754,755,756,757,758,759,760,761,892,937,1140,1247,1248,1249);
    private static final int SAND=SurfaceAssets.state("minecraft:sand"),GRAVEL=SurfaceAssets.state("minecraft:gravel"),
            SUSPICIOUS_SAND=SurfaceAssets.state("minecraft:suspicious_sand"),
            SUSPICIOUS_GRAVEL=SurfaceAssets.state("minecraft:suspicious_gravel"),CHEST=SurfaceAssets.state("minecraft:chest");
    private record Placed(FeatureRegion.Pos pos,int state,calcite.wire.NbtCodec.CompoundTag data,Long brushSeed) {}
    private record Marker(FeatureRegion.Pos pos,String name) {}
    private final StockStructureTemplates templates;
    private final FeatureFacts facts;
    private final FeatureRegion region;
    private final Set<String> ice;
    private final int cx,cz;
    private final long seed;

    OceanRuinPlacement(StockStructureTemplates templates,FeatureFacts facts,
                       FeatureRegion region,int cx,int cz,long seed) {
        this.templates=templates; this.facts=facts; this.region=region; this.cx=cx; this.cz=cz; this.seed=seed;
        ice=Set.copyOf(facts.resolve("block","#minecraft:ice"));
    }

    StructureStarts.Piece place(StructureStarts.Piece piece,WorldgenRandom random) {
        var data=new LinkedHashMap<String,Tag>(piece.extra());
        int x=integer(data,"TPX"),z=integer(data,"TPZ");
        String name=string(data,"Template"),rotation=string(data,"Rot"),biome=string(data,"BiomeType");
        int turn=-1;
        for(int i=0;i<TURNS.length;i++) if(TURNS[i].equals(rotation)) turn=i;
        if(turn<0||!name.startsWith("minecraft:underwater_ruin/")||(!biome.equals("COLD")&&!biome.equals("WARM")))
            throw new IllegalArgumentException("invalid ocean ruin");
        if(!(data.get("Integrity") instanceof FloatTag f)||!(f.value()>=0&&f.value()<=1))
            throw new IllegalArgumentException("invalid ocean ruin integrity");
        float integrity=f.value(); boolean cold=biome.equals("COLD");
        var old=piece.box();
        int spanX=old.maxX()-old.minX()+1,spanY=old.maxY()-old.minY()+1,spanZ=old.maxZ()-old.minZ()+1;
        int sizeX=(turn&1)==0?spanX:spanZ,sizeZ=(turn&1)==0?spanZ:spanX;
        int y=region.height(WorldChunk.Heightmap.OCEAN_FLOOR_WG,x,z);
        int[] end=StructureStarts.transform(sizeX-1,sizeZ-1,turn,0,0);
        y=ruinHeight(x,y,z,x+end[0],z+end[1]);
        data.put("TPY",new IntTag(y));
        var bounds=new StructureStarts.Box(old.minX(),y,old.minZ(),old.maxX(),y+spanY-1,old.maxZ());
        var template=templates.template(name);
        for(var entity:template.entityAnchors()) {
            int[] at=StructureStarts.transform(entity.x(),entity.z(),turn,0,0);
            if(inside(new FeatureRegion.Pos(x+at[0],y+entity.y(),z+at[1])))
                throw new UnsupportedOperationException("ocean ruin template entities require handoff: "+name);
        }
        if(!template.palettes().isEmpty()) {
            int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
            var ordered=new ArrayList<>(template.palettes().get(palette));
            ordered.sort(Comparator.comparingInt(this::category));
            var out=new ArrayList<Placed>();
            var markers=new ArrayList<Marker>();
            for(var block:ordered) {
                int[] at=StructureStarts.transform(block.x(),block.z(),turn,0,0);
                var p=new FeatureRegion.Pos(x+at[0],y+block.y(),z+at[1]);
                String kind=FeatureFacts.block(block.state());
                if(kind.equals("minecraft:structure_block")&&inside(p)&&block.data()!=null
                        &&block.data().children().get("mode") instanceof StringTag mode&&mode.value().equals("DATA")
                        &&block.data().children().get("metadata") instanceof StringTag marker)
                    markers.add(new Marker(p,marker.value()));
                var chance=WorldgenRandom.legacy(WorldgenRandom.positionSeed(p.x(),p.y(),p.z()));
                if(chance.nextFloat()>integrity||kind.equals("minecraft:air")||kind.equals("minecraft:structure_block")) continue;
                out.add(new Placed(p,block.state(),block.data(),null));
            }
            // Capped processing shuffles the complete processed template before clipping to this chunk.
            var randomCap=new WorldgenRandom.Legacy(seed).forkPositional().at(x,y,z);
            var order=new ArrayList<Integer>();
            for(int i=0;i<out.size();i++) order.add(i);
            for(int i=order.size();i>1;i--) Collections.swap(order,i-1,randomCap.nextInt(i));
            int replaced=0;
            for(int index:order) {
                if(replaced>=5) break;
                var row=out.get(index);
                if(!FeatureFacts.block(row.state()).equals(cold?"minecraft:gravel":"minecraft:sand")) continue;
                var loot=WorldgenRandom.legacy(WorldgenRandom.positionSeed(row.pos().x(),row.pos().y(),row.pos().z()));
                out.set(index,new Placed(row.pos(),cold?SUSPICIOUS_GRAVEL:SUSPICIOUS_SAND,row.data(),loot.nextLong()));
                replaced++;
            }
            var liquids=new StockTemplateFluids(region);
            var joins=new StockTemplateJoins(region,2);
            for(var row:out) {
                var p=row.pos();
                if(!inside(p)) continue;
                String kind=FeatureFacts.block(row.state());
                if(kind.equals("minecraft:jigsaw")) throw new UnsupportedOperationException("ocean ruin jigsaw marker");
                if(facts.blockEntity(row.state())&&row.brushSeed()==null)
                    throw new UnsupportedOperationException("ocean ruin block entity requires handoff: "+kind);
                int previous=region.state(p),state=StructureTemplatePlacement.rotate(row.state(),turn);
                if(!region.set(p,state,2))
                    throw new UnsupportedOperationException("ocean ruin write outside region");
                if(row.brushSeed()!=null&&region.blockEntity(p,kind))
                    region.lootBrushable(p,cold?"minecraft:archaeology/ocean_ruin_cold":"minecraft:archaeology/ocean_ruin_warm",row.brushSeed());
                liquids.placed(p,state,previous);
                joins.placed(p);
            }
            liquids.refill();
            joins.finish();
            // Data markers are filtered from the original template, independent of integrity.
            for(var marker:markers) {
                var p=marker.pos();
                if(marker.name().equals("chest")) {
                    int chest=FeatureFacts.property(CHEST,"waterlogged",facts.fluid(region.state(p))==1?"true":"false");
                    if(chest<0) throw new UnsupportedOperationException("ocean ruin chest waterlogging");
                    if(!region.set(p,chest,2)) throw new UnsupportedOperationException("ocean ruin chest outside region");
                    if(region.blockEntity(p,"minecraft:chest"))
                        region.lootChest(p,ruinChestTable(data),random.nextLong());
                } else if(marker.name().equals("drowned")) {
                    StockStructureMobs.spawn(region,p,"minecraft:drowned",true);
                    int replacement=p.y()>region.seaLevel()?SurfaceAssets.state("minecraft:air"):
                            SurfaceAssets.state("minecraft:water");
                    region.set(p,replacement,2);
                }
            }
        }
        return new StructureStarts.Piece(piece.id(),bounds,piece.direction(),piece.depth(),Map.copyOf(data));
    }

    private String ruinChestTable(Map<String,Tag> data) {
        return data.get("IsLarge") instanceof calcite.wire.NbtCodec.ByteTag large&&large.value()!=0
                ?"minecraft:chests/underwater_ruin_big":"minecraft:chests/underwater_ruin_small";
    }
    private int category(StockStructureTemplates.Block b) {
        if(b.data()!=null) return 2;
        return facts.collisionFull(b.state())&&!DYNAMIC.contains(FeatureFacts.blockId(b.state()))?0:1;
    }
    private int ruinHeight(int x,int y,int z,int endX,int endZ) {
        int lowest=512,top=y-1,area=0;
        for(int bz=Math.min(z,endZ);bz<=Math.max(z,endZ);bz++) for(int bx=Math.min(x,endX);bx<=Math.max(x,endX);bx++) {
            int floor=top;
            int state=region.state(new FeatureRegion.Pos(bx,floor,bz));
            while((ChunkProperties.vanilla26_4_1().air(state)||facts.fluid(state)==1||ice.contains(FeatureFacts.block(state)))
                    &&floor>region.level().minY()+1) {
                state=region.state(new FeatureRegion.Pos(bx,--floor,bz));
            }
            lowest=Math.min(lowest,floor);
            if(floor<top-2) area++;
        }
        return top-lowest>2&&area>Math.abs(x-endX)-2?lowest+1:y;
    }
    private boolean inside(FeatureRegion.Pos p) {
        return (p.x()>>4)==cx&&(p.z()>>4)==cz&&p.y()>=region.level().minY()+1&&p.y()<region.level().topExclusive();
    }
    private static int integer(Map<String,Tag> data,String key) {
        if(data.get(key) instanceof IntTag value) return value.value();
        throw new IllegalArgumentException("missing ocean ruin field "+key);
    }
    private static String string(Map<String,Tag> data,String key) {
        if(data.get(key) instanceof StringTag value) return value.value();
        throw new IllegalArgumentException("missing ocean ruin field "+key);
    }
}
