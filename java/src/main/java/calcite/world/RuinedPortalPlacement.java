package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/** Ruined portal templates, weathering, surface spread and vegetation. */
final class RuinedPortalPlacement {
    private static final String[] ROT={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final double[] CHANCE={1,1,1,1,1,1,1,.9,.9,.8,.7,.6,.4,.2};
    private final StockStructureTemplates templates;
    private final FeatureFacts facts;
    private final FeatureRegion region;
    private final int cx,cz;
    private final Set<String> protectedBlocks;
    private final StockStructureProcessors processors;
    private final int air=state("air"),netherrack=state("netherrack"),magma=state("magma_block");

    RuinedPortalPlacement(StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region,int cx,int cz) {
        this.templates=templates;this.facts=facts;this.region=region;this.cx=cx;this.cz=cz;
        protectedBlocks=Set.copyOf(facts.resolve("block","#minecraft:features_cannot_replace"));
        processors=new StockStructureProcessors(facts,region);
    }
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static boolean flag(CompoundTag c,String key){return c.children().get(key) instanceof ByteTag b&&b.value()!=0;}
    private static String text(Map<String,Tag> d,String key){return StockStructureTemplates.string(d.get(key));}
    private static int integer(Map<String,Tag> d,String key){return StockStructureTemplates.integer(d.get(key));}
    private boolean writable(FeatureRegion.Pos p){return region.canWrite(p);}
    private void set(FeatureRegion.Pos p,int state,int flags){if(writable(p))region.set(p,state,flags);}
    private boolean air(int state){return ChunkProperties.vanilla26_4_1().air(state);}

    void place(StructureStarts.Piece piece,WorldgenRandom random) {
        var data=piece.extra();var box=piece.box();
        int x=integer(data,"TPX"),y=integer(data,"TPY"),z=integer(data,"TPZ");
        int mx=box.minX()+(box.maxX()-box.minX()+1)/2,my=box.minY()+(box.maxY()-box.minY()+1)/2,
                mz=box.minZ()+(box.maxZ()-box.minZ()+1)/2;
        if(mx>>4!=cx||mz>>4!=cz)return;
        int turn=-1;
        for(int i=0;i<ROT.length;i++)if(ROT[i].equals(text(data,"Rotation")))turn=i;
        if(turn<0)throw new IllegalArgumentException("invalid portal rotation");
        int mirror=switch(text(data,"Mirror")){case "NONE"->0;case "LEFT_RIGHT"->1;case "FRONT_BACK"->2;
            default->throw new IllegalArgumentException("invalid portal mirror");};
        String placement=text(data,"VerticalPlacement");
        if(!(data.get("Properties") instanceof CompoundTag props))throw new IllegalArgumentException("missing portal properties");
        boolean cold=flag(props,"cold"),pocket=flag(props,"air_pocket"),overgrown=flag(props,"overgrown"),
                vines=flag(props,"vines"),black=flag(props,"replace_with_blackstone");
        float moss=props.children().get("mossiness") instanceof FloatTag f?f.value():0;
        var template=templates.template(text(data,"Template"));
        if(!template.palettes().isEmpty()) {
            int palette=WorldgenRandom.legacy(WorldgenRandom.positionSeed(x,y,z)).nextInt(template.palettes().size());
            var placed=new ArrayList<StockStructureProcessors.Block>();
            for(var b:template.palettes().get(palette)) {
                int bx=mirror==2?-b.x():b.x(),bz=mirror==1?-b.z():b.z();
                int[] at=StructureStarts.transform(bx,bz,turn,template.sizeX()/2,template.sizeZ()/2);
                int wx=x+at[0],wy=y+b.y(),wz=z+at[1],s=b.state();
                var pos=new FeatureRegion.Pos(wx,wy,wz);
                String name=FeatureFacts.block(s);
                if(!writable(pos)||name.equals("minecraft:structure_block")||!pocket&&name.equals("minecraft:air"))continue;
                var roll=WorldgenRandom.legacy(WorldgenRandom.positionSeed(wx,wy,wz));
                if(name.equals("minecraft:gold_block")&&roll.nextFloat()<.3f)s=air;
                else if(name.equals("minecraft:lava")) {
                    if(placement.equals("on_ocean_floor"))s=magma;
                    else if(cold)s=netherrack;
                    else if(roll.nextFloat()<.2f)s=magma;
                } else if(name.equals("minecraft:netherrack")&&!cold&&roll.nextFloat()<.07f)s=magma;
                var value=new StockStructureProcessors.Block(wx,wy,wz,s,b.data());
                value=processors.apply(Map.of("processor_type","minecraft:block_age","mossiness",moss),value,b.y(),x,y,z);
                if(protectedBlocks.contains(FeatureFacts.block(region.state(pos))))continue;
                value=processors.apply(Map.of("processor_type","minecraft:lava_submerged_block"),value,b.y(),x,y,z);
                if(black)value=processors.apply(Map.of("processor_type","minecraft:blackstone_replace"),value,b.y(),x,y,z);
                s=StockBlockTransforms.rotate(StockBlockTransforms.mirror(value.state(),mirror),turn);
                placed.add(new StockStructureProcessors.Block(wx,wy,wz,s,value.data()));
            }
            for(var b:placed) {
                var p=new FeatureRegion.Pos(b.x(),b.y(),b.z());
                set(p,b.state(),2);
                if(facts.blockEntity(b.state())) {
                    long seed=b.data()!=null&&b.data().children().containsKey("LootTable")?random.nextLong():0;
                    region.templateEntity(p,b.state(),b.data(),seed);
                }
            }
            if(!template.entityAnchors().isEmpty())throw new UnsupportedOperationException("ruined portal template entities");
        }
        spread(box,placement,cold,overgrown,random);
        for(int bx=box.minX()+1;bx<box.maxX();bx++)for(int bz=box.minZ()+1;bz<box.maxZ();bz++) {
            var p=new FeatureRegion.Pos(bx,box.minY(),bz);
            if(FeatureFacts.block(region.state(p)).equals("minecraft:netherrack"))drip(p.move(0,-1,0),placement,cold,random);
        }
        if(vines||overgrown)for(int bz=box.minZ();bz<=box.maxZ();bz++)for(int by=box.minY();by<=box.maxY();by++)
            for(int bx=box.minX();bx<=box.maxX();bx++) {
                var p=new FeatureRegion.Pos(bx,by,bz);
                if(vines)vines(p,random);
                if(overgrown)leaves(p,random);
            }
    }

    private boolean replaces(int s,String placement) {
        String name=FeatureFacts.block(s);
        return !name.equals("minecraft:air")&&!name.equals("minecraft:obsidian")&&!protectedBlocks.contains(name)
                &&(placement.equals("in_nether")||!name.equals("minecraft:lava"));
    }
    private void rack(FeatureRegion.Pos p,String placement,boolean cold,WorldgenRandom random) {
        if(writable(p)&&replaces(region.state(p),placement))set(p,!cold&&random.nextFloat()<.07f?magma:netherrack,3);
    }
    private void drip(FeatureRegion.Pos p,String placement,boolean cold,WorldgenRandom random) {
        rack(p,placement,cold,random);
        for(int i=0;i<8&&random.nextFloat()<.5f;i++){p=p.move(0,-1,0);rack(p,placement,cold,random);}
    }
    private void leaves(FeatureRegion.Pos p,WorldgenRandom random) {
        if(random.nextFloat()<.5f&&FeatureFacts.block(region.state(p)).equals("minecraft:netherrack")
                &&air(region.state(p.move(0,1,0)))) {
            int leaves=FeatureFacts.property(state("jungle_leaves"),"persistent","true");
            set(p.move(0,1,0),leaves,3);
        }
    }
    private void vines(FeatureRegion.Pos p,WorldgenRandom random) {
        int s=region.state(p);
        if(air(s)||FeatureFacts.block(s).equals("minecraft:vine"))return;
        int d=random.nextInt(4);
        int[] dx={0,1,0,-1},dz={1,0,-1,0};
        String[] opposite={"north","west","south","east"};
        var target=p.move(dx[d],0,dz[d]);
        if(air(region.state(target))&&facts.collisionFace(s,switch(d){case 0->3;case 1->5;case 2->2;default->4;}))
            set(target,FeatureFacts.property(state("vine"),opposite[d],"true"),3);
    }
    private void spread(StructureStarts.Box box,String placement,boolean cold,boolean overgrown,WorldgenRandom random) {
        boolean ocean=placement.equals("on_ocean_floor"),follow=ocean||placement.equals("on_land_surface");
        int x=box.minX()+(box.maxX()-box.minX()+1)/2,z=box.minZ()+(box.maxZ()-box.minZ()+1)/2;
        int width=((box.maxX()-box.minX()+1)+(box.maxZ()-box.minZ()+1))/2;
        int adjust=random.nextInt(Math.max(1,8-width/2));
        for(int bx=x-14;bx<=x+14;bx++)for(int bz=z-14;bz<=z+14;bz++) {
            int distance=Math.abs(bx-x)+Math.abs(bz-z)+adjust;
            if(distance>=14||random.nextDouble()>=CHANCE[distance])continue;
            int surface=region.height(ocean?WorldChunk.Heightmap.OCEAN_FLOOR_WG:WorldChunk.Heightmap.WORLD_SURFACE_WG,bx,bz)-1;
            int by=follow?surface:Math.min(box.minY(),surface);
            var p=new FeatureRegion.Pos(bx,by,bz);
            if(Math.abs(by-box.minY())<=3&&writable(p)&&replaces(region.state(p),placement)) {
                rack(p,placement,cold,random);
                if(overgrown)leaves(p,random);
                drip(p.move(0,-1,0),placement,cold,random);
            }
        }
    }
}
