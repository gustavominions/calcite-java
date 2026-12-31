package calcite.world;

import calcite.world.FeatureRegion.Pos;
import static calcite.world.StockPlacementPlan.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Explicitly placed simple blocks through the actual depth-first placement modifier chain. */
final class PlacedBlockFeature {
    @FunctionalInterface interface Yield { void visit(Pos p); }
    @FunctionalInterface interface Modifier { void apply(FeatureRegion w,WorldgenRandom r,Pos p,Yield next); }
    @FunctionalInterface interface Builder { boolean place(FeatureRegion w,WorldgenRandom r,Pos p); }
    private static final int MAX_BRANCHES=1<<16;
    private final List<Modifier> steps;
    private final StockPlacementPlan flat;
    private final Builder builder;
    private final FeaturePredicates predicates;
    private final FeatureProviders providers;
    private final FeatureFacts facts;
    private final CarverProviders.Bounds bounds;
    private final Supplier<StockStructureTemplates> templates;
    private final CustomFeatureHook customFeatures;
    private final StockFeatureCatalog catalog;
    private final int catalogId;

    PlacedBlockFeature(Object raw,FeatureFacts facts,CarverProviders.Bounds bounds) { this(raw,facts,bounds,()->null,0); }
    PlacedBlockFeature(Object raw,FeatureFacts facts,CarverProviders.Bounds bounds,StockStructureTemplates templates) {
        this(raw,facts,bounds,()->templates,0);
    }

    static PlacedBlockFeature withTemplateSource(Object raw,FeatureFacts facts,CarverProviders.Bounds bounds,
                                                  Supplier<StockStructureTemplates> templates) {
        return new PlacedBlockFeature(raw,facts,bounds,templates,0);
    }

    /** Explicit detached capability; ordinary world generation does not supply it. */
    static PlacedBlockFeature withCustomFeatureHook(Object raw,FeatureFacts facts,CarverProviders.Bounds bounds,
                                                   Supplier<StockStructureTemplates> templates,CustomFeatureHook customFeatures) {
        return new PlacedBlockFeature(raw,facts,bounds,templates,0,java.util.Objects.requireNonNull(customFeatures));
    }

    static PlacedBlockFeature withStockCatalog(Object raw,StockFeatureCatalog catalog){
        return catalog.readPlaced(raw,0,null);
    }
    int catalogId(){return catalogId;}
    int configuredId(){return builder instanceof StockFeatureCatalog.Configured plan?plan.id():-1;}

    private PlacedBlockFeature(Object raw,FeatureFacts facts,CarverProviders.Bounds bounds,
                               Supplier<StockStructureTemplates> templates,int nesting) {
        this(raw,facts,bounds,templates,nesting,null,StockFeatureCatalog.lazy(facts,bounds,templates),null);
    }

    private PlacedBlockFeature(Object raw,FeatureFacts facts,CarverProviders.Bounds bounds,
                               Supplier<StockStructureTemplates> templates,int nesting,CustomFeatureHook customFeatures) {
        this(raw,facts,bounds,templates,nesting,customFeatures,null,null);
    }

    PlacedBlockFeature(Object raw,FeatureFacts facts,CarverProviders.Bounds bounds,
                       Supplier<StockStructureTemplates> templates,int nesting,CustomFeatureHook customFeatures,
                       StockFeatureCatalog catalog,StockFeatureCatalog.ReadDepth depth) {
        StockFeatureCatalog.enter(nesting,depth);
        this.bounds=bounds;this.facts=facts;this.templates=templates;this.customFeatures=customFeatures;this.catalog=catalog;
        if(catalog!=null){
            if(customFeatures!=null||!catalog.matches(facts,bounds))throw new IllegalArgumentException("foreign stock feature catalog");
            predicates=catalog.predicates();providers=catalog.providers();
        }else{
            predicates=new FeaturePredicates(facts,bounds,customFeatures);providers=new FeatureProviders(facts,predicates);
        }
        var selected=raw instanceof String name&&customFeatures!=null
                ?customFeatures.definition("placed_feature",name):java.util.Optional.<Map<?,?>>empty();
        var m=selected.isPresent()?selected.orElseThrow():SurfaceAssets.map(raw instanceof String name?facts.definition("placed_feature",name):raw);
        var modifiers=new ArrayList<Modifier>();
        for(var d:ClimateRouter.list(selected.isPresent()?CustomFeatureHook.placement(m.get("placement")):m.get("placement"))) {
            if(modifiers.size()==64) throw new IllegalArgumentException("too many feature placement modifiers");
            modifiers.add(readModifier(d));
        }
        flat=catalog==null?null:StockPlacementPlan.compile(modifiers,bounds);
        // Preserve the original scalar callback dispatch for ordinary,
        // retained, legacy, and selected/custom execution.
        steps=modifiers.stream().map(StockPlacementPlan::scalar).toList();
        if(selected.isPresent()){
            // This explicit selected-pack extension admits only selected custom
            // configured types. Do not silently use stock facts for an overriding pack.
            Object feature=m.get("feature");
            var config=feature instanceof String name?customFeatures.definition("feature",name)
                    .orElseThrow(()->new IllegalArgumentException("missing selected custom feature "+name)):SurfaceAssets.map(feature);
            if(!customFeatures.selectedType(config))throw new IllegalArgumentException("unselected custom feature definition");
            builder=customFeatures.prepare(ClimateRouter.qualified(SurfaceAssets.text(config.get("type"))),config)::place;
        }else builder=readFeature(m.get("feature"),nesting,depth);
        catalogId=catalog==null?-1:catalog.appendPlaced();
    }

    byte[] placementOpcodes(){return flat==null?new byte[0]:flat.opcodes();}
    private boolean execute(FeatureRegion world,WorldgenRandom r,Pos at){
        return flat!=null&&world.nativePlacementPlan()&&r.underlyingSource() instanceof WorldgenRandom.Xoroshiro&&world.facts()==facts
                ?flat.place(world,r,at,builder):visit(world,r,at,0);
    }
    boolean place(FeatureRegion world,WorldgenRandom r,Pos at) {
        if(customFeatures!=null&&!customFeatures.supportsDeclaredPlacement(world))return false;
        return world.whilePlacing(null,null,()->execute(world,r,at));
    }
    boolean registered(FeatureRegion world,WorldgenRandom r,Pos at,FeatureSchedule schedule,String name) {
        if(customFeatures!=null&&!customFeatures.supportsDeclaredPlacement(world))return false;
        return world.whilePlacing(schedule,name,()->execute(world,r,at));
    }
    private boolean visit(FeatureRegion world,WorldgenRandom r,Pos at,int index) {
        world.placementStep();
        if(index==steps.size()) return builder.place(world,r,at);
        boolean[] success={false};
        steps.get(index).apply(world,r,at,next->{ if(visit(world,r,next,index+1)) success[0]=true; });
        return success[0];
    }

    private PlacedBlockFeature nested(Object raw,int nesting,StockFeatureCatalog.ReadDepth depth) {
        return catalog==null?new PlacedBlockFeature(raw,facts,bounds,templates,nesting+1,customFeatures,null,depth)
                :catalog.readPlaced(raw,nesting+1,depth);
    }

    private List<PlacedBlockFeature> nestedSet(Object raw,int nesting,StockFeatureCatalog.ReadDepth depth) {
        if(raw==null) throw new IllegalArgumentException("missing placed features");
        if(raw instanceof String name&&name.startsWith("#"))
            return facts.resolve("worldgen/placed_feature",name).stream().map(id->nested(id,nesting,depth)).toList();
        var entries=raw instanceof List<?> list?list:List.of(raw);
        return entries.stream().map(each->nested(each,nesting,depth)).toList();
    }

    private Builder readFeature(Object raw,int nesting,StockFeatureCatalog.ReadDepth depth) {
        return catalog==null?readFeatureDirect(raw,nesting,depth)
                :catalog.readFeature(raw,nesting,depth,this::readFeatureDirect);
    }

    private Builder readFeatureDirect(Object raw,int nesting,StockFeatureCatalog.ReadDepth depth) {
        if(raw instanceof String name&&customFeatures!=null){
            var bound=customFeatures.definition("feature",name);
            if(bound.isPresent()){
                var configured=bound.orElseThrow();
                if(!customFeatures.selectedType(configured))throw new IllegalArgumentException("unselected custom feature definition "+name);
                return customFeatures.prepare(ClimateRouter.qualified(SurfaceAssets.text(configured.get("type"))),configured)::place;
            }
        }
        if(raw instanceof String name&&ClimateRouter.qualified(name).equals("minecraft:bonus_chest"))
            return PlacedBlockFeature::bonusChest;
        var m=SurfaceAssets.map(raw instanceof String name?facts.definition("feature",name):raw);
        return switch(ClimateRouter.qualified(SurfaceAssets.text(m.get("type")))) {
            case "minecraft:bonus_chest" -> PlacedBlockFeature::bonusChest;
            case "minecraft:template" -> {
                var feature=new TemplateDecoration(templates,facts);
                yield (w,r,p)->feature.template(m,w,r,p);
            }
            case "minecraft:fossil" -> {
                var feature=new TemplateDecoration(templates,facts);
                yield (w,r,p)->feature.fossil(m,w,r,p);
            }
            case "minecraft:simple_block" -> {
                var provider=providers.read(m.get("to_place"));
                boolean scheduled=m.containsKey("schedule_tick")&&SurfaceAssets.bool(m.get("schedule_tick"));
                yield (w,r,p)->{
                    int state=provider.get(w,r,p);
                    if(state<0||!predicates.survives(w,p,state)) return false;
                    String block=FeatureFacts.block(state);
                    if(block.equals("minecraft:pale_moss_carpet")) {
                        MossCarpetPlacement.place(w,p);
                        if(scheduled)w.schedule(false,FeatureFacts.blockId(w.state(p)),p,0);
                        return true;
                    }
                    if(facts.doublePlant(state)) {
                        int lower=FeatureFacts.property(state,"half","lower"),upper=FeatureFacts.property(state,"half","upper");
                        var above=p.move(0,1,0);
                        int replacement=w.state(above);
                        if(!ChunkProperties.vanilla26_4_1().air(replacement)&&!(w.facts().fluid(state)==w.facts().fluid(replacement)
                                &&w.facts().fluidAmount(state)==w.facts().fluidAmount(replacement)&&w.facts().replaceable(replacement))) return false;
                        w.set(p,waterlogged(w,p,lower),2);w.set(above,waterlogged(w,above,upper),2);
                    } else w.set(p,state,2);
                    if(scheduled) w.schedule(false,FeatureFacts.blockId(w.state(p)),p,0);
                    return true;
                };
            }
            case "minecraft:huge_brown_mushroom","minecraft:huge_red_mushroom" ->
                    HugeMushroomDecoration.read(m,providers,predicates,facts)::place;
            case "minecraft:bamboo" -> BambooDecoration.read(m,facts)::place;
            case "minecraft:block_blob" -> blockBlob(SurfaceAssets.state(m.get("state")),predicates.read(m.get("can_place_on")));
            case "minecraft:block_pile" -> blockPile(providers.read(m.get("state_provider")));
            case "minecraft:block_column" -> blockColumn(m);
            case "minecraft:disk" -> disk(m);
            case "minecraft:ore" -> new OreFeatures(m,facts)::vein;
            case "minecraft:scattered_ore" -> new OreFeatures(m,facts)::scatter;
            case "minecraft:replace_single_block" -> new OreFeatures(m,facts)::replace;
            case "minecraft:spring_feature" -> spring(m);
            case "minecraft:freeze_top_layer" -> (w,r,p)->freezeTop(w,p);
            case "minecraft:underwater_magma" -> OverworldDecoration.Magma.read(m)::place;
            case "minecraft:fallen_tree" -> new FallenTreeDecoration(m,providers,facts)::place;
            case "minecraft:tree" -> new TreeDecoration(m,providers,facts,()->{
                Object patch=facts.findDefinition("feature","minecraft:pale_moss_patch");
                if(patch==null)return null;
                // Native tree decorators read the named configured moss
                // patch directly, not a synthetic placed-feature entry.
                return catalog!=null?readFeature("minecraft:pale_moss_patch",nesting+1,depth)
                        :nested(Map.of("feature",patch,"placement",List.of()),nesting,depth).builder;
            })::place;
            case "minecraft:vegetation_patch","minecraft:waterlogged_vegetation_patch" -> {
                var vegetation=nested(m.get("vegetation_feature"),nesting,depth);
                yield new VegetationPatch(m,facts,providers,vegetation,
                        ClimateRouter.qualified(SurfaceAssets.text(m.get("type"))).equals("minecraft:waterlogged_vegetation_patch"))::place;
            }
            case "minecraft:root_system" -> new RootSystemDecoration(m,facts,providers,predicates,
                    nested(m.get("feature"),nesting,depth))::place;
            case "minecraft:speleothem" -> new PointedCaveDecoration(m,facts)::place;
            case "minecraft:speleothem_cluster" -> new PointedCaveDecoration.Cluster(m,facts)::place;
            case "minecraft:large_speleothem" -> new LargePointedCave(m,facts)::place;
            case "minecraft:sculk_patch" -> new SculkPatchDecoration(m,facts)::place;
            case "minecraft:crevasse" -> new CrevasseDecoration(m,providers,predicates)::place;
            case "minecraft:vines" -> WorldIceAndVines::vine;
            case "minecraft:blue_ice" -> WorldIceAndVines::blueIce;
            case "minecraft:spike" -> {
                int state=SurfaceAssets.state(m.get("state"));
                var on=predicates.read(m.get("can_place_on"));
                var replace=predicates.read(m.get("can_replace"));
                yield (w,r,p)->WorldIceAndVines.spike(w,r,p,state,on,replace);
            }
            case "minecraft:coral_tree","minecraft:coral_claw" -> {
                var coral=new CoralDecoration(nested(m.get("feature"),nesting,depth));
                yield ClimateRouter.qualified(SurfaceAssets.text(m.get("type"))).equals("minecraft:coral_tree")
                        ? coral::tree : coral::claw;
            }
            case "minecraft:iceberg" -> {
                int state=SurfaceAssets.state(m.get("state"));
                yield (w,r,p)->new IcebergDecoration(state).place(w,r,p);
            }
            case "minecraft:monster_room" -> new DungeonDecoration(facts)::place;
            case "minecraft:geode" -> new GeodeDecoration(m,providers,facts)::place;
            case "minecraft:lake" -> OverworldDecoration.Lake.read(m,providers,predicates)::place;
            case "minecraft:multiface_growth" -> OverworldDecoration.Multiface.read(m,facts)::place;
            case "minecraft:end_island" -> PlacedBlockFeature::endIsland;
            case "minecraft:random_neighbor_spread" -> NetherDecoration.Spread.read(m,providers,predicates,facts)::place;
            case "minecraft:delta_feature" -> NetherDecoration.Delta.read(m)::place;
            case "minecraft:netherrack_replace_blobs" -> NetherDecoration.Blobs.read(m)::place;
            case "minecraft:stepped_column_cluster" -> NetherDecoration.Columns.read(m,providers,predicates,facts)::place;
            case "minecraft:huge_fungus" -> NetherDecoration.Fungus.read(m,predicates)::place;
            case "minecraft:single_block_pillar" -> {
                var provider=providers.read(m.get("block"));
                FeaturePredicates.Test replace=m.containsKey("can_replace")?predicates.read(m.get("can_replace")):(w,p)->true;
                int step=switch(SurfaceAssets.text(m.get("direction"))) {
                    case "up" -> 1;
                    case "down" -> -1;
                    default -> throw new IllegalArgumentException("Expected a vertical direction");
                };
                float chance=m.containsKey("chance_to_continue")?(float)SurfaceAssets.number(m.get("chance_to_continue")):1.0f;
                if(chance<0||chance>1) throw new IllegalArgumentException("pillar chance outside codec range");
                var cap=m.containsKey("cap_feature")?nested(m.get("cap_feature"),nesting,depth):null;
                yield (w,r,p)->{
                    var at=p;
                    while(replace.at(w,at)&&r.nextFloat()<chance&&!w.outside(at.y())) {
                        w.placementStep();
                        w.set(at,provider.state(w,r,at),2);
                        at=at.move(0,step,0);
                    }
                    if(cap!=null) cap.place(w,r,at.move(0,-step,0));
                    return true;
                };
            }
            case "minecraft:projected_random_patchy_square" -> {
                var provider=providers.read(m.get("block"));
                var through=predicates.read(m.get("project_through"));
                var size=CarverProviders.integer(m.get("size"),1,16).sample();
                int max=SurfaceAssets.i(m.get("max_projection_height"));
                if(max<0) throw new IllegalArgumentException("negative patch projection height");
                yield (w,r,p)->{
                    int range=size.draw(r),bound=range*range+1;
                    for(int dx=-range;dx<=range;dx++) for(int dz=-range;dz<=range;dz++) {
                        if(r.nextInt(bound)>=bound-Math.abs(dx)*Math.abs(dz)) continue;
                        var at=p.move(dx,0,dz);
                        int drops=max;
                        while(through.at(w,at.move(0,-1,0))) {
                            w.placementStep();
                            at=at.move(0,-1,0);
                            if(--drops<=0) break;
                        }
                        w.set(at,provider.get(w,r,at),2);
                    }
                    return true;
                };
            }
            case "minecraft:chorus_plant" -> EndDecoration::chorus;
            case "minecraft:end_gateway" -> {
                var gateway=EndDecoration.Gateway.read(m);
                yield (w,r,p)->gateway.place(w,p);
            }
            case "minecraft:end_spike" -> EndDecoration.Spikes.read(m)::place;
            case "minecraft:end_podium" -> {
                boolean active=m.containsKey("active")&&SurfaceAssets.bool(m.get("active"));
                yield (w,r,p)->EndDecoration.podium(w,p,active);
            }
            case "minecraft:void_start_platform" -> (w,r,p)->voidPlatform(w,p);
            case "minecraft:end_platform" -> (w,r,p)->endPlatform(w,p);
            case "minecraft:overlay" -> {
                Object holders=m.get("features");
                var options=nestedSet(holders,nesting,depth);
                if(options.isEmpty()) throw new IllegalArgumentException("Holder set must not be empty");
                yield (w,r,p)->{
                    boolean changed=false;
                    for(var item:options) changed|=item.place(w,r,p);
                    return changed;
                };
            }
            case "minecraft:fill_layer" -> {
                int h=SurfaceAssets.i(m.get("height")),state=SurfaceAssets.state(m.get("state"));
                if(h<0||h>4064) throw new IllegalArgumentException("fill layer is outside codec range");
                yield (w,r,p)->{
                    int y=w.level().minY()+h;
                    for(int x=0;x<16;x++) for(int z=0;z<16;z++) {
                        var at=new Pos(p.x()+x,y,p.z()+z);
                        if(PROPERTIES.air(w.state(at))) w.set(at,state,2);
                    }
                    return true;
                };
            }
            case "minecraft:no_op" -> (w,r,p)->true;
            case "minecraft:random_boolean_selector" -> {
                var yes=nested(m.get("feature_true"),nesting,depth);
                var no=nested(m.get("feature_false"),nesting,depth);
                yield (w,r,p)->(r.nextBoolean()?yes:no).place(w,r,p);
            }
            case "minecraft:simple_random_selector","minecraft:sequence" -> {
                var options=nestedSet(m.get("features"),nesting,depth);
                if(options.isEmpty()) throw new IllegalArgumentException("Holder set must not be empty");
                if("minecraft:sequence".equals(ClimateRouter.qualified(SurfaceAssets.text(m.get("type"))))) {
                    yield (w,r,p)->{
                        for(var item:options) if(!item.place(w,r,p)) return false;
                        return true;
                    };
                }
                yield (w,r,p)->options.get(r.nextInt(options.size())).place(w,r,p);
            }
            case "minecraft:random_selector" -> {
                record Selection(PlacedBlockFeature placed,float chance) {}
                var options=new ArrayList<Selection>();
                for(var row:ClimateRouter.list(m.get("features"))) {
                    var entry=SurfaceAssets.map(row);
                    var placed=nested(entry.get("feature"),nesting,depth);
                    options.add(new Selection(placed,CarverProviders.floatField(entry,"chance",0f,1f)));
                }
                var fallback=nested(m.get("default"),nesting,depth);
                yield (w,r,p)->{
                    for(var choice:options) if(r.nextFloat()<choice.chance) return choice.placed.place(w,r,p);
                    return fallback.place(w,r,p);
                };
            }
            case "minecraft:weighted_random_selector" -> {
                record Selection(PlacedBlockFeature placed,int weight) {}
                var options=new ArrayList<Selection>();
                long sum=0;
                for(var row:ClimateRouter.list(m.get("features"))) {
                    var entry=SurfaceAssets.map(row);
                    int weight=selectorWeight(entry.get("weight"));
                    if(weight<0) throw new IllegalArgumentException("Value must be non-negative: "+weight);
                    options.add(new Selection(nested(entry.get("data"),nesting,depth),weight));
                    sum+=weight;
                }
                if(sum>Integer.MAX_VALUE) throw new IllegalArgumentException("Sum of weights must be <= 2147483647");
                int bound=(int)sum;
                yield (w,r,p)->{
                    if(bound==0) return false;
                    int chosen=r.nextInt(bound);
                    for(var choice:options) if((chosen-=choice.weight)<0) return choice.placed.place(w,r,p);
                    throw new IllegalStateException("weighted placed feature escaped its range");
                };
            }
            default -> {
                String kind=ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));
                if(customFeatures==null||!customFeatures.has(kind))
                    throw new IllegalArgumentException("unknown configured feature type: "+m.get("type"));
                yield customFeatures.prepare(kind,m)::place;
            }
        };
    }

    private static int selectorWeight(Object value) {
        if(value instanceof Boolean b) return b?1:0;
        if(value instanceof BigDecimal n) {
            if(Math.abs((long)n.scale())>=10_000||n.precision()>10_000)
                throw new IllegalArgumentException("feature selector weight exceeds decimal bounds");
            return n.intValue();
        }
        if(value instanceof Number n&&Double.isFinite(n.doubleValue())) return n.intValue();
        throw new IllegalArgumentException("expected numeric feature selector weight");
    }

    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int[][] OFFSETS={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
    private static boolean bonusChest(FeatureRegion w,WorldgenRandom r,Pos p) {
        int[] xs=new int[16],zs=new int[16];
        for(int i=0;i<16;i++) { xs[i]=((p.x()>>4)<<4)+i;zs[i]=((p.z()>>4)<<4)+i; }
        shuffle(xs,r);shuffle(zs,r);
        int chest=SurfaceAssets.state("minecraft:chest"),torch=SurfaceAssets.state("minecraft:torch");
        var predicates=new FeaturePredicates(w.facts(),new CarverProviders.Bounds(w.level().minY(),w.level().height(),w.level().minY()));
        for(int x:xs)for(int z:zs) {
            int y=w.height(WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES,x,z);
            Pos at=new Pos(x,y,z);
            if(!PROPERTIES.air(w.state(at))&&!w.facts().collisionEmpty(w.state(at)))continue;
            if(!w.set(at,chest,2))continue;
            if(w.blockEntity(at,"minecraft:chest"))w.lootChest(at,"minecraft:chests/spawn_bonus_chest",r.nextLong());
            for(int[] d:new int[][]{{0,-1},{1,0},{0,1},{-1,0}}) {
                Pos next=at.move(d[0],0,d[1]);
                if(predicates.survives(w,next,torch))w.set(next,torch,2);
            }
            return true;
        }
        return false;
    }
    private static void shuffle(int[] values,WorldgenRandom random) {
        for(int n=values.length;n>1;n--) {
            int j=random.nextInt(n),old=values[n-1];values[n-1]=values[j];values[j]=old;
        }
    }

    private static Builder blockBlob(int state,FeaturePredicates.Test canPlaceOn) {
        return (w,r,p)->{
            int floor=w.level().minY()+3;
            while(p.y()>floor&&!canPlaceOn.at(w,p.move(0,-1,0))) p=p.move(0,-1,0);
            if(p.y()<=floor) return false;
            for(int i=0;i<3;i++) {
                int xr=r.nextInt(2),yr=r.nextInt(2),zr=r.nextInt(2);
                float radius=(xr+yr+zr)*.333f+.5f;
                float limit=radius*radius;
                for(int z=-zr;z<=zr;z++) for(int y=-yr;y<=yr;y++) for(int x=-xr;x<=xr;x++)
                    if(x*x+y*y+z*z<=limit) w.set(p.move(x,y,z),state,3);
                p=p.move(-1+r.nextInt(2),-r.nextInt(2),-1+r.nextInt(2));
            }
            return true;
        };
    }

    private static Builder blockPile(FeatureProviders.Provider provider) {
        return (w,r,p)->{
            if(p.y()<w.level().minY()+5) return false;
            int xr=2+r.nextInt(2),zr=2+r.nextInt(2);
            for(int z=-zr;z<=zr;z++) for(int y=0;y<2;y++) for(int x=-xr;x<=xr;x++) {
                if((float)(x*x+z*z)>r.nextFloat()*10f-r.nextFloat()*6f&&(double)r.nextFloat()>=.031) continue;
                var at=p.move(x,y,z);
                if(!PROPERTIES.air(w.state(at))) continue;
                int below=w.state(at.move(0,-1,0));
                if(FeatureFacts.block(below).equals("minecraft:dirt_path")?r.nextBoolean():w.facts().sturdy(below,1)) {
                    w.set(at,provider.state(w,r,at),260);
                }
            }
            return true;
        };
    }

    private Builder blockColumn(Map<?,?> raw) {
        var draws=new ArrayList<CarverProviders.IntDraw>();
        var choices=new ArrayList<FeatureProviders.Provider>();
        for(var one:ClimateRouter.list(raw.get("layers"))) {
            var m=SurfaceAssets.map(one);
            draws.add(CarverProviders.integer(m.get("height"),0,Integer.MAX_VALUE).sample());
            choices.add(providers.read(m.get("provider")));
        }
        var test=predicates.read(raw.get("allowed_placement"));
        int[] d=OFFSETS[FeaturePredicates.direction(SurfaceAssets.text(raw.get("direction")))];
        boolean tip=SurfaceAssets.bool(raw.get("prioritize_tip"));
        return (w,r,p)->{
            int[] height=new int[draws.size()];
            int sum=0;
            for(int i=0;i<height.length;i++) {
                height[i]=draws.get(i).draw(r);
                if(height[i]>MAX_BRANCHES-sum) throw new IllegalArgumentException("placed column exceeds block budget");
                sum+=height[i];
            }
            if(sum==0) return false;
            for(int i=0;i<sum;i++) {
                int s=i+1;
                if(test.at(w,p.move(s*d[0],s*d[1],s*d[2]))) continue;
                for(int remove=sum-i,k=tip?0:height.length-1;remove>0&&k>=0&&k<height.length;k+=tip?1:-1) {
                    int take=Math.min(remove,height[k]);
                    height[k]-=take; remove-=take;
                }
                break;
            }
            for(int layer=0;layer<height.length;layer++) for(int i=0;i<height[layer];i++) {
                int next=choices.get(layer).state(w,r,p);
                w.set(p,next,2); p=p.move(d[0],d[1],d[2]);
            }
            return true;
        };
    }

    private Builder disk(Map<?,?> m) {
        var provider=providers.read(m.get("state_provider"));
        var target=predicates.read(m.get("target"));
        var radius=CarverProviders.integer(m.get("radius"),0,8).sample();
        int half=SurfaceAssets.i(m.get("half_height"));
        if(half<0||half>4) throw new IllegalArgumentException("feature disk height");
        return (w,r,p)->{
            int n=radius.draw(r); boolean changed=false;
            for(int z=-n;z<=n;z++) for(int x=-n;x<=n;x++) {
                if(x*x+z*z>n*n) continue;
                boolean above=false;
                for(int y=half;y>=-half;y--) {
                    var at=p.move(x,y,z);
                    if(target.at(w,at)) {
                        int state=provider.get(w,r,at);
                        if(state<0) continue;
                        w.set(at,state,2); changed=true;
                        if(!above) for(int offset=1;offset<=2;offset++) {
                            var mark=at.move(0,offset,0);
                            if(PROPERTIES.air(w.state(mark))) break;
                            w.mark(mark);
                        }
                        above=true;
                    } else above=false;
                }
            }
            return changed;
        };
    }

    private Builder spring(Map<?,?> m) {
        var state=SurfaceAssets.map(m.get("state"));
        String id=ClimateRouter.qualified(SurfaceAssets.text(state.get("id")));
        int fluid=switch(id) {
            case "minecraft:empty" -> 0;
            case "minecraft:water" -> 1;
            case "minecraft:lava" -> 2;
            default -> throw new UnsupportedOperationException("unsupported spring fluid "+id);
        };
        int legacy=FeatureRegion.AIR;
        if(fluid!=0) {
            boolean source=true; int amount=8;
            if(state.containsKey("properties")) {
                var props=SurfaceAssets.map(state.get("properties"));
                source=!"false".equals(props.get("source"));
                if(props.get("level") instanceof String txt) try {
                    int value=Integer.parseInt(txt);
                    if(value>=1&&value<=8) amount=value;
                } catch(NumberFormatException ignored) { }
            }
            int blockLevel=source?0:(amount==8?8:8-amount);
            legacy=FeatureFacts.property(SurfaceAssets.state(id),"level",Integer.toString(blockLevel));
        }
        int replacement=legacy;
        boolean needsBelow=!m.containsKey("requires_block_below")||SurfaceAssets.bool(m.get("requires_block_below"));
        int rock=m.containsKey("rock_count")?SurfaceAssets.i(m.get("rock_count")):4;
        int hole=m.containsKey("hole_count")?SurfaceAssets.i(m.get("hole_count")):1;
        var valid=Set.copyOf(facts.resolve("block",m.get("valid_blocks")));
        return (w,r,p)->{
            if(!valid.contains(FeatureFacts.block(w.state(p.move(0,1,0))))) return false;
            if(needsBelow&&!valid.contains(FeatureFacts.block(w.state(p.move(0,-1,0))))) return false;
            int stateHere=w.state(p);
            if(!PROPERTIES.air(stateHere)&&!valid.contains(FeatureFacts.block(stateHere))) return false;
            int[] around={w.state(p.move(-1,0,0)),w.state(p.move(1,0,0)),w.state(p.move(0,0,-1)),
                    w.state(p.move(0,0,1)),w.state(p.move(0,-1,0))};
            int rocks=0,holes=0;
            for(int one:around) { if(valid.contains(FeatureFacts.block(one))) rocks++; if(PROPERTIES.air(one)) holes++; }
            if(rocks!=rock||holes!=hole) return false;
            w.set(p,replacement,2); w.schedule(true,fluid,p,0);
            return true;
        };
    }

    private static boolean endIsland(FeatureRegion world,WorldgenRandom random,Pos at) {
        int stone=SurfaceAssets.state("minecraft:end_stone");
        float size=random.nextInt(3)+4.0f;
        for(int dy=0;size>0.5f;dy--) {
            int start=(int)Math.floor(-size),end=(int)Math.ceil(size);
            float limit=(size+1.0f)*(size+1.0f);
            for(int dx=start;dx<=end;dx++) for(int dz=start;dz<=end;dz++)
                if(dx*dx+dz*dz<=limit) world.set(at.move(dx,dy,dz),stone,3);
            size-=random.nextInt(2)+0.5f;
        }
        return true;
    }

    private static boolean voidPlatform(FeatureRegion world,Pos at) {
        int cx=at.x()>>4,cz=at.z()>>4;
        if(cx< -1||cx>1||cz< -1||cz>1) return true;
        int center=SurfaceAssets.state("minecraft:cobblestone"),stone=SurfaceAssets.state("minecraft:stone");
        for(int z=cz*16;z<cz*16+16;z++) for(int x=cx*16;x<cx*16+16;x++)
            if(Math.max(Math.abs(8-x),Math.abs(8-z))<=16)
                world.set(new Pos(x,at.y()+3,z),x==8&&z==8?center:stone,2);
        return true;
    }

    private static boolean endPlatform(FeatureRegion world,Pos at) {
        int obsidian=SurfaceAssets.state("minecraft:obsidian");
        for(int dz=-2;dz<=2;dz++) for(int dx=-2;dx<=2;dx++) for(int dy=-1;dy<=2;dy++) {
            var target=at.move(dx,dy,dz);
            int state=dy==-1?obsidian:FeatureRegion.AIR;
            if(FeatureFacts.blockId(world.state(target))!=FeatureFacts.blockId(state)) world.set(target,state,3);
        }
        return true;
    }

    private boolean freezeTop(FeatureRegion w,Pos origin) {
        int ice=SurfaceAssets.state("minecraft:ice"),snow=SurfaceAssets.state("minecraft:snow");
        var temperature=w.temperatureColumn();
        for(int dx=0;dx<16;dx++) for(int dz=0;dz<16;dz++) {
            int x=origin.x()+dx,z=origin.z()+dz,y=w.height(WorldChunk.Heightmap.MOTION_BLOCKING,x,z);
            var top=new Pos(x,y,z); var below=top.move(0,-1,0);
            String biome=w.biome(top);
            temperature.reset(x,z);
            if(temperature.cold(biome,below.y(),w.seaLevel())&&!w.outside(below.y())) {
                int surface=w.state(below);
                if(FeatureFacts.block(surface).equals("minecraft:water")&&facts.fluidSource(surface)) w.set(below,ice,2);
            }
            if(facts.precipitates(biome)&&temperature.cold(biome,y,w.seaLevel())&&!w.outside(y)) {
                int occupied=w.state(top);
                if((PROPERTIES.air(occupied)||FeatureFacts.block(occupied).equals("minecraft:snow"))&&predicates.survives(w,top,snow)) {
                    w.set(top,snow,2);
                    int placed=FeatureFacts.property(w.state(below),"snowy","true");
                    if(placed>=0) w.set(below,placed,2);
                }
            }
        }
        return true;
    }

    private static int waterlogged(FeatureRegion region,Pos pos,int state) {
        int copy=FeatureFacts.property(state,"waterlogged",Boolean.toString(region.facts().fluid(region.state(pos))==1));
        return copy<0?state:copy;
    }

    private Modifier readModifier(Object raw) { return readModifier(raw,0); }

    private Modifier readModifier(Object raw,int depth) {
        if(depth>48) throw new IllegalArgumentException("nested feature modifier depth");
        var m=SurfaceAssets.map(raw);
        String type=ClimateRouter.qualified(SurfaceAssets.text(m.get("type")));
        return switch(type) {
            case "minecraft:in_square" -> op(SQUARE,null,(w,r,p,y)->y.visit(p.move(r.nextInt(16),0,r.nextInt(16))));
            case "minecraft:count" -> {
                var count=CarverProviders.integer(m.get("count"),0,4096).sample();
                yield op(CarverProviders.flatIntegerKind(m.get("count"))>=0?COUNT:0,count,
                        (w,r,p,y)->{ for(int i=0,n=count.draw(r);i<n;i++) y.visit(p); });
            }
            case "minecraft:height_range" -> {
                var height=CarverProviders.height(m.get("height"));
                yield op(CarverProviders.flatHeight(m.get("height"))?HEIGHT:0,height,
                        (w,r,p,y)->y.visit(new Pos(p.x(),height.draw(r,bounds),p.z())));
            }
            case "minecraft:heightmap" -> {
                var kind=FeaturePredicates.heightmap(m.get("heightmap"));
                yield op(HEIGHTMAP,kind,(w,r,p,y)->{
                    int h=w.height(kind,p.x(),p.z());
                    if(h>w.level().minY()) y.visit(new Pos(p.x(),h,p.z()));
                });
            }
            case "minecraft:block_predicate_filter" -> {
                var condition=predicates.read(m.get("predicate"));
                var program=catalog==null?null:StockPredicateProgram.compile(facts,bounds,m.get("predicate"));
                yield op(program!=null?FILTER:0,new Predicate(program,condition),(w,r,p,y)->{ if(condition.at(w,p)) y.visit(p); });
            }
            case "minecraft:rarity_filter" -> {
                int chance=SurfaceAssets.i(m.get("chance"));
                if(chance<=0) throw new IllegalArgumentException("invalid feature rarity");
                yield op(RARITY,1f/chance,(w,r,p,y)->{ if(r.nextFloat()<1f/chance) y.visit(p); });
            }
            case "minecraft:random_chance" -> {
                float probability=(float)SurfaceAssets.number(m.get("chance"));
                yield op(CHANCE,probability,(w,r,p,y)->{ if(r.nextFloat()<probability) y.visit(p); });
            }
            case "minecraft:offset" -> {
                var xp=CarverProviders.integer(m.get("x"),-16,16);
                var yp=CarverProviders.integer(m.get("y"),-16,16);
                var zp=CarverProviders.integer(m.get("z"),-16,16);
                var x=xp.sample();var y=yp.sample();var z=zp.sample();
                int xk=CarverProviders.flatIntegerKind(m.get("x")),yk=CarverProviders.flatIntegerKind(m.get("y")),zk=CarverProviders.flatIntegerKind(m.get("z"));
                Modifier scalar=(w,r,p,next)->next.visit(p.move(x.draw(r),y.draw(r),z.draw(r)));
                if(xk==0&&yk==0&&zk==0)yield op(OFFSET_CONSTANT,new Deltas(xp.min(),yp.min(),zp.min()),scalar);
                yield op(xk>=0&&yk>=0&&zk>=0?OFFSET_RANDOM:0,new Offset(x,y,z),scalar);
            }
            case "minecraft:randomly_selected" -> {
                var options=ClimateRouter.list(m.get("placements")).stream().map(v->scalar(readModifier(v,depth+1))).toList();
                if(options.isEmpty()) throw new IllegalArgumentException("empty choice of modifiers");
                yield (w,r,p,next)->options.get(r.nextInt(options.size())).apply(w,r,p,next);
            }
            case "minecraft:fixed_placement" -> {
                var absolute=new ArrayList<Pos>();
                for(var rawPos:ClimateRouter.list(m.get("positions"))) {
                    var p=ClimateRouter.list(rawPos);
                    if(p.size()!=3) throw new IllegalArgumentException("Input is not a list of 3 ints");
                    absolute.add(new Pos(SurfaceAssets.i(p.get(0)),SurfaceAssets.i(p.get(1)),SurfaceAssets.i(p.get(2))));
                }
                if(absolute.isEmpty())throw new IllegalArgumentException("List must have contents");
                yield (w,r,p,next)->{
                    for(var to:absolute) if((p.x()>>4)==(to.x()>>4)&&(p.z()>>4)==(to.z()>>4)) next.visit(to);
                };
            }
            case "minecraft:environment_scan" -> {
                int direction=switch(SurfaceAssets.text(m.get("direction_of_search"))) {
                    case "up" -> 1; case "down" -> -1; default -> throw new IllegalArgumentException("Expected a vertical direction");
                };
                var target=predicates.read(m.get("target_condition"));
                FeaturePredicates.Test allowed=m.containsKey("allowed_search_condition")?predicates.read(m.get("allowed_search_condition")):FeaturePredicates.TRUE;
                int count=SurfaceAssets.i(m.get("max_steps"));
                if(count<1||count>32) throw new IllegalArgumentException("feature scan step limit");
                var targetPlan=catalog==null?null:StockPredicateProgram.compile(facts,bounds,m.get("target_condition"));
                var allowedPlan=catalog==null?null:StockPredicateProgram.compile(facts,bounds,m.get("allowed_search_condition"));
                yield op(targetPlan!=null&&allowedPlan!=null?SCAN:0,
                        new Scan(direction,count,new Predicate(targetPlan,target),new Predicate(allowedPlan,allowed)),(w,r,p,next)->{
                    var match=FeaturePredicates.scan(w,p,direction,count,target,allowed);
                    if(match!=null)next.visit(match);
                });
            }
            case "minecraft:noise_based_count" -> {
                int ratio=SurfaceAssets.i(m.get("noise_to_count_ratio"));
                double factor=SurfaceAssets.number(m.get("noise_factor")),offset=m.containsKey("noise_offset")?SurfaceAssets.number(m.get("noise_offset")):0d;
                yield op(NOISE_COUNT,new NoiseCount(ratio,factor,offset),(w,r,p,next)->{
                    int count=(int)Math.ceil(((double)INFO.sample(p.x()/factor,p.z()/factor)+offset)*ratio);
                    for(int i=0;i<count;i++) next.visit(p);
                });
            }
            case "minecraft:noise_threshold_count" -> {
                int below=SurfaceAssets.i(m.get("below_noise")),above=SurfaceAssets.i(m.get("above_noise"));
                double threshold=SurfaceAssets.number(m.get("noise_level"));
                yield op(NOISE_THRESHOLD,new NoiseThreshold(threshold,below,above),(w,r,p,next)->{
                    int count=(double)INFO.sample(p.x()/200d,p.z()/200d)<threshold?below:above;
                    for(int i=0;i<count;i++) next.visit(p);
                });
            }
            case "minecraft:count_on_every_layer" -> {
                var provider=CarverProviders.integer(m.get("count"),0,256).sample();
                yield (w,r,p,next)->{
                    var output=new ArrayList<Pos>();
                    for(int layer=0;layer<w.level().height();layer++) {
                        boolean found=false;
                        for(int i=0;i<provider.draw(r);i++) {
                            int x=p.x()+r.nextInt(16),z=p.z()+r.nextInt(16);
                            int y=layer(w,x,z,w.height(WorldChunk.Heightmap.MOTION_BLOCKING,x,z),layer);
                            if(y!=Integer.MAX_VALUE) {
                                found=true;
                                if(output.size()>=MAX_BRANCHES) throw new IllegalArgumentException("feature layer expansion budget exceeded");
                                output.add(new Pos(x,y,z));
                            }
                        }
                        if(!found) break;
                    }
                    for(var at:output) next.visit(at);
                };
            }
            case "minecraft:cuboid" -> {
                var xz=CarverProviders.integer(m.get("xz_size"),1,16).sample();
                var ys=CarverProviders.integer(m.get("y_size"),1,16).sample();
                boolean edge=!m.containsKey("include_edges")||SurfaceAssets.bool(m.get("include_edges"));
                boolean interior=!m.containsKey("include_interior")||SurfaceAssets.bool(m.get("include_interior"));
                yield (w,r,p,next)->{
                    int sy=ys.draw(r),sx=xz.draw(r),sz=xz.draw(r);
                    for(int x=0;x<sx;x++) for(int y=0;y<sy;y++) for(int z=0;z<sz;z++) {
                        int faces=(x==0||x==sx-1?1:0)+(y==0||y==sy-1?1:0)+(z==0||z==sz-1?1:0);
                        if((edge||faces<2)&&(interior||faces>0)) next.visit(p.move(x,y,z));
                    }
                };
            }
            case "minecraft:surface_relative_threshold_filter" -> {
                var kind=FeaturePredicates.heightmap(m.get("heightmap"));
                int min=m.containsKey("min_inclusive")?SurfaceAssets.i(m.get("min_inclusive")):Integer.MIN_VALUE;
                int max=m.containsKey("max_inclusive")?SurfaceAssets.i(m.get("max_inclusive")):Integer.MAX_VALUE;
                yield op(RELATIVE,new Relative(kind,min,max),(w,r,p,y)->{
                    long h=w.height(kind,p.x(),p.z());
                    if(p.y()>=h+min&&p.y()<=h+max) y.visit(p);
                });
            }
            case "minecraft:surface_water_depth_filter" -> {
                int max=SurfaceAssets.i(m.get("max_water_depth"));
                yield op(WATER,max,(w,r,p,y)->{ if(w.height(WorldChunk.Heightmap.WORLD_SURFACE,p.x(),p.z())
                        -w.height(WorldChunk.Heightmap.OCEAN_FLOOR,p.x(),p.z())<=max) y.visit(p); });
            }
            case "minecraft:biome" -> op(BIOME,null,(w,r,p,y)->{ if(w.allowsBiome(p)) y.visit(p); });
            default -> throw new IllegalArgumentException("unknown feature placement modifier: "+type);
        };
    }

    // Native on_ground: an empty section cannot contain an empty-to-floor
    // transition. Keep the current state across section boundaries and use
    // the held chunk's flat section rows directly instead of resolving a
    // region position at every y. Only the pinned stock registry is admitted.
    private static final class LayerBlocks {
        private static final byte EMPTY=1, BEDROCK=2;
        private static final byte[] KINDS=create();

        private static byte[] create(){
            var kinds=new byte[PROPERTIES.stateCount()];
            for(int state=0;state<kinds.length;state++){
                String block=FeatureFacts.block(state);
                if(PROPERTIES.air(state)||block.equals("minecraft:water")||block.equals("minecraft:lava"))
                    kinds[state]=EMPTY;
                else if(block.equals("minecraft:bedrock"))kinds[state]=BEDROCK;
            }
            return kinds;
        }
    }

    private static int layer(FeatureRegion region,int x,int z,int start,int seek) {
        var chunk=region.chunk(x,z);
        byte[] kinds=LayerBlocks.KINDS;
        if(chunk==null||chunk.properties.stateCount()!=kinds.length)
            return layerScalar(region,x,z,start,seek);
        int bottom=chunk.level.minY(),height=chunk.level.height();
        if(start<=bottom)return Integer.MAX_VALUE;
        int y=Math.min(start,chunk.level.topExclusive())-bottom;
        int column=(z&15)*16+(x&15);
        boolean empty=y>=height||chunk.nonAir[y>>4]==0||kinds[chunk.presentBlock((y<<8)|column)]==LayerBlocks.EMPTY;
        int seen=0;
        while(y>0){
            int section=(y-1)>>4,lower=section<<4;
            if(chunk.nonAir[section]==0){
                empty=true;
                y=lower;
                continue;
            }
            int index=((y-1)<<8)|column;
            while(y>lower){
                byte kind=kinds[chunk.presentBlock(index)];
                boolean belowEmpty=kind==LayerBlocks.EMPTY;
                if(empty&&!belowEmpty&&kind!=LayerBlocks.BEDROCK&&seen++==seek)return y+bottom;
                empty=belowEmpty;
                index-=256;
                y--;
            }
        }
        return Integer.MAX_VALUE;
    }

    private static int layerScalar(FeatureRegion region,int x,int z,int start,int seek) {
        int current=region.state(new Pos(x,start,z)),at=0;
        for(int y=start;y>region.level().minY();y--) {
            int below=region.state(new Pos(x,y-1,z));
            if(!layerEmpty(below)&&layerEmpty(current)&&!FeatureFacts.block(below).equals("minecraft:bedrock")&&at++==seek) return y;
            current=below;
        }
        return Integer.MAX_VALUE;
    }

    private static boolean layerEmpty(int state) {
        String block=FeatureFacts.block(state);
        return ChunkProperties.vanilla26_4_1().air(state)||block.equals("minecraft:water")||block.equals("minecraft:lava");
    }
}
