package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Bounded detached planning for actual ordinary dry live tree placement.
 * No acquisition, saved mutation or publication capability is exposed here. */
public final class StockLiveTreePlan {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private static final int DIRT=state("dirt"),GRASS=state("grass_block"),STONE=state("stone"),AIR=state("air"),ROOTED_DIRT=state("rooted_dirt"),PODZOL=state("podzol[snowy=false]");
    private static final int SHELF=R.blockTypeId("minecraft:shelf_mushroom");
    private static final int SIDE=12,DOWN=2,UP=23;
    private static final Set<String> NAMES=Set.of("oak","fancy_oak","birch","spruce","jungle_tree_no_vine",
            "acacia","cherry","dark_oak","pale_oak_bonemeal","red_poplar","orange_poplar","yellow_poplar","azalea_tree","mega_spruce","mega_pine");
    private static final int AZALEA=R.blockTypeId("minecraft:azalea"),FLOWERING_AZALEA=R.blockTypeId("minecraft:flowering_azalea");
    private static final Set<String> SAPLINGS=Set.of("oak_sapling","birch_sapling","spruce_sapling",
            "jungle_sapling","acacia_sapling","cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling");
    private final FeatureFacts facts;
    private final Map<String,TreeDecoration> compiled=new HashMap<>();
    public record Write(BlockPos pos,int before,int after,int flags){}
    public record Face(BlockPos pos,int direction){}
    public static final class Plan {
        private final String feature;private final List<Write> edits,journal;private final List<Face> edges;
        private final WorldgenRandom.Legacy.State random;private final boolean success;
        private Plan(String feature,List<Write> edits,List<Write> journal,List<Face> edges,WorldgenRandom.Legacy.State random,boolean success){
            this.feature=feature;this.edits=List.copyOf(edits);this.journal=List.copyOf(journal);
            this.edges=List.copyOf(edges);this.random=random;this.success=success;
        }
        public String feature(){return feature;}public List<Write> edits(){return edits;}
        public List<Write> journal(){return journal;}public List<Face> edges(){return edges;}
        public WorldgenRandom.Legacy.State random(){return random;}public boolean success(){return success;}
    }
    static final class Outside extends RuntimeException{Outside(){super(null,null,false,false);}}
    static final class Capture {
        final BlockPos origin;final int down,up;
        final List<Write> writes=new ArrayList<>();final List<Face> edges=new ArrayList<>();
        Capture(BlockPos root,int down,int up){origin=root;this.down=down;this.up=up;}
        void check(Pos p){if(Math.abs(p.x()-origin.x())>SIDE||Math.abs(p.z()-origin.z())>SIDE||
                p.y()<origin.y()-down||p.y()>origin.y()+up)throw new Outside();}
        void write(Pos p,int state,int flags,int old){
            check(p);
            if(flags!=19||writes.size()>=4096||!safeTreeState(old)||!safeTreeState(state))throw new Outside();
            writes.add(new Write(pos(p),old,state,flags));
        }
        void finish(TreeVoxelShape shape){
            shape.faces((p,d)->{
                check(p);check(FeaturePredicates.step(p,d));if(edges.size()>=8192)throw new Outside();
                edges.add(new Face(pos(p),d));
            });
        }
    }
    private static BlockPos pos(Pos p){return new BlockPos(p.x(),p.y(),p.z());}
    private static int state(String n){return BlockStateSyntax.parse(R,n,false).state();}
    private static String name(int s){return R.blockName(R.blockType(s)).substring(10);}
    private static boolean simple(int s){return PROPERTIES.air(s)||s==DIRT||s==GRASS||s==STONE;}
    private static boolean safeTreeState(int s){
        if(simple(s)||s==ROOTED_DIRT||s==PODZOL)return true;
        String n=name(s),text=R.commandText(s);
        return n.equals("shelf_mushroom")||n.endsWith("_log")||n.endsWith("_leaves")&&text.contains("persistent=false")&&text.contains("waterlogged=false");
    }
    StockLiveTreePlan(FeatureFacts facts){this.facts=facts;}
    public static StockLiveTreePlan open(Path facts)throws IOException{return new StockLiveTreePlan(FeatureFacts.open(facts));}
    public static boolean supported(String feature){return NAMES.contains(feature);}
    private static boolean giantSpruce(String feature){return feature.equals("mega_spruce")||feature.equals("mega_pine");}
    private static String saplingOf(String feature){
        return switch(feature){
            case "fancy_oak" -> "oak_sapling";
            case "jungle_tree_no_vine" -> "jungle_sapling";
            case "pale_oak_bonemeal" -> "pale_oak_sapling";
            case "red_poplar","orange_poplar","yellow_poplar" -> "poplar_sapling";
            case "azalea_tree" -> "azalea";
            case "mega_spruce","mega_pine" -> "spruce_sapling";
            default -> feature+"_sapling";
        };
    }
    public static boolean azalea(int s){return s>=0&&s<R.blockStates().size()&&
            (R.blockType(s)==AZALEA||R.blockType(s)==FLOWERING_AZALEA);}
    public static boolean source(int s){return s>=0&&s<R.blockStates().size()&&(azalea(s)||SAPLINGS.contains(name(s)));}
    public boolean dry(int s){return s>=0&&s<R.blockStates().size()&&facts.fluid(s)==0;}
    /** Authenticated stock authored flower tag/TreeGrower base-height owner. */
    public boolean flower(int s){return s<0||s>=R.blockStates().size()||facts.inRequiredBlockTag(s,"minecraft:flowers");}
    public int shortestHeight(String sapling){
        String feature=switch(sapling){
            case "dark_oak_sapling","pale_oak_sapling"->null;
            case "jungle_sapling"->"jungle_tree_no_vine";
            case "poplar_sapling"->"red_poplar";
            case "azalea","flowering_azalea"->"azalea_tree";
            case "oak_sapling","birch_sapling","spruce_sapling","acacia_sapling","cherry_sapling"->sapling.substring(0,sapling.length()-8);
            default->throw new IllegalArgumentException("unadmitted sapling");
        };
        if(feature==null)return 0;
        var config=SurfaceAssets.map(facts.definition("feature",feature));
        return SurfaceAssets.i(SurfaceAssets.map(config.get("trunk_placer")).get("base_height"));
    }
    public static boolean validWrite(Write w){
        int a=w.before(),b=w.after();
        if(a<0||b<0||a>=R.blockStates().size()||b>=R.blockStates().size())return false;
        return switch(w.flags()){
            case 818->source(a)&&b==AIR;
            case 19->safeTreeState(a)&&safeTreeState(b);
            case 260->a==AIR&&source(b);
            default->false;
        };
    }
    /** Copy real held columns only. Bounds include the entire shape-notice
     * halo; nothing outside the checked dry window can be read or written. */
    public Optional<Plan> prepare(String feature,BlockPos root,List<BlockPos> sources,List<WorldChunk> held,WorldgenRandom.Legacy.State initial){
        if(!supported(feature)||held.size()!=9||sources.size()!=1&&sources.size()!=4||!sources.contains(root))return Optional.empty();
        int base=(sources.size()==4?2:1);boolean azaleaTree=feature.equals("azalea_tree"),giant=giantSpruce(feature);
        if((giant||feature.equals("dark_oak")||feature.equals("pale_oak_bonemeal"))!=(base==2))return Optional.empty();
        // Giant spruce/pine has height at most29, a crown up to17
        // and ground decorator scans to lowest trunk y−3. Keep the old
        // bounds for every other feature and include its deferred halo.
        int down=giant?6:DOWN,up=giant?34:UP;
        var sourceSet=new HashSet<>(sources);if(sourceSet.size()!=sources.size())return Optional.empty();
        for(int z=0;z<base;z++)for(int x=0;x<base;x++)if(!sourceSet.contains(new BlockPos(root.x()+x,root.y(),root.z()+z)))return Optional.empty();
        int min=held.getFirst().minY(),max=held.getFirst().maxYExclusive(),cx=root.x()>>4,cz=root.z()>>4;
        if(root.y()-down<min||root.y()+up>=max||root.x()<-29999988||root.x()>=29999988||root.z()<-29999988||root.z()>=29999988)return Optional.empty();
        for(var c:held)if(c.minY()!=min||c.maxYExclusive()!=max)return Optional.empty();
        // Tight section-aligned storage; the actual native tree height
        // precondition is strictly within the verified full world bounds.
        int lo=(root.y()-down)&~15,hi=((root.y()+up)>>4<<4)+16;
        var bounds=new NoiseTerrain.Level(lo,hi-lo);
        int[][] cells=new int[9][bounds.height()*256];
        var saved=new HashMap<BlockPos,Integer>();
        for(int z=root.z()-SIDE;z<=root.z()+SIDE;z++)for(int x=root.x()-SIDE;x<=root.x()+SIDE;x++){
            int index=((z>>4)-cz+1)*3+((x>>4)-cx+1);
            if(index<0||index>=9)return Optional.empty();
            var c=held.get(index);
            for(int y=root.y()-down;y<=root.y()+up;y++){
                int s=c.block(x&15,y,z&15);
                var p=y==root.y()&&x>=root.x()&&x<root.x()+base&&z>=root.z()&&z<root.z()+base?new BlockPos(x,y,z):null;
                if(p!=null){
                    if(!source(s)||(azaleaTree?!azalea(s):!name(s).equals(saplingOf(feature))))return Optional.empty();
                    saved.put(p,s);s=AIR;
                }else if(s<0||s>=R.blockStates().size()||!simple(s))return Optional.empty();
                cells[index][((y-lo)<<8)|((z&15)<<4)|(x&15)]=s;
            }
        }
        if(saved.size()!=sources.size()||!azaleaTree&&saved.values().stream().noneMatch(s->R.commandText(s).contains("stage=1")))return Optional.empty();
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int i=0;i<9;i++){
            var b=new NoiseTerrain.Chunk(bounds,cells[i],new int[256],new int[256],
                    Collections.nCopies(bounds.height()/16,List.of()));
            chunks.add(new FeatureRegion.Chunk(b));
        }
        var capture=new Capture(root,down,up);
        var region=FeatureRegion.withRetainedBiomes(cx,cz,facts,chunks,0L,(x,y,z)->{throw new Outside();},null,0,bounds.height()).liveTree(capture);
        var source=WorldgenRandom.Legacy.fromState(initial);
        var random=new WorldgenRandom(source);
        final boolean success;
        try{
            var tree=compiled.computeIfAbsent(feature,id->{
                var config=SurfaceAssets.map(facts.definition("feature",id));
                var decorators=ClimateRouter.list(config.get("decorators"));
                boolean poplar=saplingOf(id).equals("poplar_sapling");
                boolean admitted=decorators.isEmpty()&&!giant&&!poplar;
                if(decorators.size()==1){
                    var dec=SurfaceAssets.map(decorators.getFirst());
                    String kind=SurfaceAssets.text(dec.get("type"));
                    admitted=poplar&&kind.equals("minecraft:shelf_mushroom")||
                            giant&&kind.equals("minecraft:alter_ground")&&"minecraft:podzol_beneath_tree".equals(dec.get("provider"));
                }
                if(!SurfaceAssets.text(config.get("type")).equals("minecraft:tree")||!admitted||config.containsKey("root_placer"))throw new Outside();
                var providers=new FeatureProviders(facts,new FeaturePredicates(facts,new CarverProviders.Bounds(min,max-min,0)));
                return new TreeDecoration(config,providers,facts,()->{throw new Outside();});
            });
            success=tree.place(region,random,new Pos(root.x(),root.y(),root.z()));
            // Check exact authored decorator journals before publishing.
            // A shelf must retain a full poplar-log support and every
            // podzol write must stay within the native ground search.
            for(var w:capture.writes){
                // Azalea's authored below-trunk provider has exactly one
                // rooted-dirt write, immediately beneath the selected shrub.
                if(w.after()==ROOTED_DIRT&&(!azaleaTree||!w.pos().equals(new BlockPos(root.x(),root.y()-1,root.z()))))throw new Outside();
                if(w.after()==PODZOL&&(!giant||w.pos().y()<root.y()-4||w.pos().y()>root.y()+1||
                        w.before()!=DIRT&&w.before()!=GRASS&&w.before()!=PODZOL))throw new Outside();
                if(R.blockType(w.after())!=SHELF)continue;
                if(!saplingOf(feature).equals("poplar_sapling"))throw new Outside();
                int face=FeaturePredicates.facing(w.after());
                var o=w.pos();var p=new Pos(o.x(),o.y(),o.z());
                int support=region.state(FeaturePredicates.step(p,face^1));
                if(!name(support).equals("poplar_log")||!facts.sturdy(support,face))throw new Outside();
            }
        }catch(Outside|FeatureRegion.OutOfRegion|UnsupportedOperationException unsupported){return Optional.empty();}
        // A refusal after partial placement is not a known no-op.
        if(!success&&!capture.writes.isEmpty()||success&&(capture.writes.isEmpty()||capture.edges.isEmpty()))return Optional.empty();
        var edits=new ArrayList<Write>();
        for(var p:sources)edits.add(new Write(p,saved.get(p),AIR,818));
        edits.addAll(capture.writes);
        if(!success)for(var p:sources)edits.add(new Write(p,AIR,saved.get(p),260));
        return Optional.of(new Plan(feature,edits,capture.writes,capture.edges,source.snapshot(),success));
    }
}
