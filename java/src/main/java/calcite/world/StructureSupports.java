package calcite.world;

/** Native StructurePiece.fillColumnDown and mansion afterPlace support rules. */
final class StructureSupports {
    private static final int GLOW=FeatureFacts.blockId(SurfaceAssets.state("minecraft:glow_lichen")),
            SEAGRASS=FeatureFacts.blockId(SurfaceAssets.state("minecraft:seagrass")),
            TALL_GRASS=FeatureFacts.blockId(SurfaceAssets.state("minecraft:tall_seagrass"));
    private static final int COBBLE=SurfaceAssets.state("minecraft:cobblestone");
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();

    private StructureSupports() {}

    static boolean replaceable(FeatureFacts facts,int state) {
        if(PROPERTIES.air(state)||facts.liquid(state))return true;
        int block=FeatureFacts.blockId(state);
        return block==GLOW||block==SEAGRASS||block==TALL_GRASS;
    }

    /** The caller has already checked its original piece area for the top. */
    static void fillDown(FeatureRegion region,FeatureRegion.Pos p,int state,boolean requireWrite) {
        int stop=region.level().minY()+1;
        var facts=region.facts();
        while(p.y()>stop&&replaceable(facts,region.state(p))) {
            if(!region.set(p,state,2)&&requireWrite)
                throw new UnsupportedOperationException("swamp hut support outside region");
            p=p.move(0,-1,0);
        }
    }

    /** The mansion's bottom plane; unlike fillColumnDown it stops on plants
     * and waterlogged solids, and may reach one row closer to the bottom. */
    static void mansionAfter(FeatureRegion region,StructureStarts.Start start,int cx,int cz) {
        if(start.pieces().isEmpty())return;
        int floor=start.pieces().stream().mapToInt(p->p.box().minY()).min().orElseThrow();
        var facts=region.facts();
        for(int x=cx<<4;x<(cx<<4)+16;x++)for(int z=cz<<4;z<(cz<<4)+16;z++) {
            if(PROPERTIES.air(region.state(new FeatureRegion.Pos(x,floor,z))))continue;
            boolean inside=false;
            for(var piece:start.pieces()) {
                var b=piece.box();
                if(x>=b.minX()&&x<=b.maxX()&&floor>=b.minY()&&floor<=b.maxY()&&z>=b.minZ()&&z<=b.maxZ()) {
                    inside=true;
                    break;
                }
            }
            if(!inside)continue;
            for(int y=floor-1;y>region.level().minY();y--) {
                var p=new FeatureRegion.Pos(x,y,z);
                int prior=region.state(p);
                if(!PROPERTIES.air(prior)&&!facts.liquid(prior))break;
                region.set(p,COBBLE,2);
            }
        }
    }
}
