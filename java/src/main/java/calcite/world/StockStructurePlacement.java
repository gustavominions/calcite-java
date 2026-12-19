package calcite.world;

import java.util.List;

/** Places referenced starts in registry order before the features of each generation step. */
final class StockStructurePlacement {
    private static final List<String> STEPS=List.of("raw_generation","lakes","local_modifications",
            "underground_structures","surface_structures","strongholds","underground_ores",
            "underground_decoration","fluid_springs","vegetal_decoration","top_layer_modification");
    private final StructureAssets assets;
    private final StructureStarts starts;
    private final StructureReferences references;
    private final StructureTemplatePlacement templates;
    private final ScatteredStructurePlacement scattered;
    private final DesertPyramidPlacement pyramids;
    private final JungleTemplePlacement temples;
    private final SwampHutPlacement huts;
    private final IglooPlacement igloos;
    private final ShipwreckPlacement shipwrecks;
    private final OceanRuinPlacement ruins;
    private final int cx,cz;
    private final long seed;
    private final NoiseTerrain.Level level;

    StockStructurePlacement(StructureAssets assets,StructureStarts starts,StockStructureTemplates templates,
                            FeatureFacts facts,FeatureRegion region,ChunkPos pos,long seed) {
        this.assets=assets; this.starts=starts; cx=pos.x(); cz=pos.z(); level=region.level(); this.seed=seed;
        references=new StructureReferences(assets,starts,cx,cz);
        this.templates=new StructureTemplatePlacement(templates,facts,region,cx,cz);
        scattered=new ScatteredStructurePlacement(region,facts,cx,cz);
        pyramids=new DesertPyramidPlacement(region,facts,cx,cz,seed);
        temples=new JungleTemplePlacement(region,facts,cx,cz);
        huts=new SwampHutPlacement(region,cx,cz);
        igloos=new IglooPlacement(templates,facts,region,cx,cz);
        shipwrecks=new ShipwreckPlacement(templates,this.templates,facts,region,cx,cz);
        ruins=new OceanRuinPlacement(templates,this.templates,facts,region,cx,cz,seed);
    }

    void step(int step) {
        int index=0;
        for(String id:assets.registryOrder()) {
            var definition=assets.definition(id);
            int at=STEPS.indexOf(SurfaceAssets.text(definition.get("step")));
            if(at<0) throw new UnsupportedOperationException("unknown structure step for "+id);
            if(at!=step) continue;
            int current=index++;
            var referenced=references.startsFor(id,starts);
            if(referenced.isEmpty()) continue;
            var random=WorldgenRandom.xoroshiro(0);
            long decoration=random.setDecorationSeed(seed,cx<<4,cz<<4);
            random.setFeatureSeed(decoration,current,step);
            for(var start:referenced) for(int i=0;i<start.pieces().size();i++) {
                var piece=start.pieces().get(i);
                var b=piece.box(); int x=cx<<4,z=cz<<4;
                if(b.maxX()<x||b.minX()>x+15||b.maxZ()<z||b.minZ()>z+15
                        ||b.maxY()<level.minY()+1||b.minY()>=level.topExclusive()) continue;
                if(piece.id().equals("minecraft:btp")) {
                    var updated=scattered.treasure(piece,random);
                    if(updated!=piece) starts.replacePiece(start,i,updated);
                } else if(piece.id().equals("minecraft:tedp")) {
                    var updated=pyramids.place(piece,random);
                    starts.replacePiece(start,i,updated);
                } else if(piece.id().equals("minecraft:tejp")) {
                    var updated=temples.place(piece,random);
                    if(updated!=piece) starts.replacePiece(start,i,updated);
                } else if(piece.id().equals("minecraft:tesh")) {
                    var updated=huts.place(piece);
                    if(updated!=piece) starts.replacePiece(start,i,updated);
                } else if(piece.id().equals("minecraft:iglu")) {
                    var updated=igloos.place(piece,random);
                    starts.replacePiece(start,i,updated);
                } else if(piece.id().equals("minecraft:shipwreck")) {
                    var updated=shipwrecks.place(piece,random);
                    starts.replacePiece(start,i,updated);
                } else if(piece.id().equals("minecraft:orp")) {
                    var updated=ruins.place(piece,random);
                    starts.replacePiece(start,i,updated);
                } else templates.place(piece);
            }
        }
    }
}
