package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Detached tree placement from stock trunk, foliage and root definitions. */
final class TreeDecoration {
    static final class EmptySpread extends IllegalArgumentException {
        EmptySpread() { super("Bound must be positive"); }
    }

    private static final int FLAGS=19;
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private final FeatureProviders.Provider trunk,soil,leaf;
    private final PlacedBlockFeature.Builder mossPatch;
    private final Set<String> replaces,logs,leavesTag;
    private final Set<String> trunkThrough;
    private final int base,randA,randB,height,spreadAttempts,limit,upperLimit,lower,upper,middle,clipped;
    private final boolean fancyTrunk,forking,spruce,pine,ignoreVines,three,authoredStock;
    private final String trunkType,leafType;
    private final Map<?,?> trunkConfig,leafConfig;
    private final MangroveRoots roots;
    private final CarverProviders.IntDraw radius,offset,canopyHeight;
    private final List<TreeDecorators.Plan> decorators;

    TreeDecoration(Map<?,?> raw,FeatureProviders providers,FeatureFacts facts,Supplier<PlacedBlockFeature.Builder> readMossPatch) {
        authoredStock=facts.ownsStockConfiguredFeature(raw);
        var tr=SurfaceAssets.map(raw.get("trunk_placer"));
        var fo=SurfaceAssets.map(raw.get("foliage_placer"));
        var size=SurfaceAssets.map(raw.get("minimum_size"));
        trunkType=kind(tr);leafType=kind(fo);String sizeType=kind(size);
        trunkConfig=tr;leafConfig=fo;
        roots=raw.containsKey("root_placer")?new MangroveRoots(SurfaceAssets.map(raw.get("root_placer")),providers,facts):null;
        if(!Set.of("minecraft:straight_trunk_placer","minecraft:fancy_trunk_placer","minecraft:forking_trunk_placer",
                "minecraft:giant_trunk_placer","minecraft:mega_jungle_trunk_placer","minecraft:dark_oak_trunk_placer",
                "minecraft:bending_trunk_placer","minecraft:upwards_branching_trunk_placer","minecraft:cherry_trunk_placer",
                "minecraft:poplar_trunk_placer").contains(trunkType))
            throw new UnsupportedOperationException("tree trunk or root placer not yet ported: "+trunkType);
        if(!Set.of("minecraft:blob_foliage_placer","minecraft:bush_foliage_placer","minecraft:fancy_foliage_placer",
                "minecraft:spruce_foliage_placer","minecraft:pine_foliage_placer","minecraft:acacia_foliage_placer",
                "minecraft:dark_oak_foliage_placer","minecraft:jungle_foliage_placer","minecraft:mega_pine_foliage_placer",
                "minecraft:random_spread_foliage_placer","minecraft:cherry_foliage_placer","minecraft:poplar_foliage_placer").contains(leafType))
            throw new UnsupportedOperationException("tree foliage placer not yet ported: "+leafType);
        if(!sizeType.equals("minecraft:two_layers_feature_size")&&!sizeType.equals("minecraft:three_layers_feature_size"))
            throw new IllegalArgumentException("tree size codec "+sizeType);
        fancyTrunk=trunkType.equals("minecraft:fancy_trunk_placer");
        forking=trunkType.equals("minecraft:forking_trunk_placer");
        spruce=leafType.equals("minecraft:spruce_foliage_placer");
        pine=leafType.equals("minecraft:pine_foliage_placer");
        three=sizeType.equals("minecraft:three_layers_feature_size");
        trunk=providers.read(raw.get("trunk_provider")); soil=providers.read(raw.get("below_trunk_provider")); leaf=providers.read(raw.get("foliage_provider"));
        base=required(tr,"base_height",0,32);randA=required(tr,"height_rand_a",0,24);randB=required(tr,"height_rand_b",0,24);
        validateTrunk(tr);
        if(leafType.equals("minecraft:cherry_foliage_placer")) {
            TreeDecorators.chance(fo,"wide_bottom_layer_hole_chance");
            TreeDecorators.chance(fo,"corner_hole_chance");
            TreeDecorators.chance(fo,"hanging_leaves_chance");
            TreeDecorators.chance(fo,"hanging_leaves_extension_chance");
        } else if(leafType.equals("minecraft:poplar_foliage_placer")) TreeDecorators.chance(fo,"side_hole_chance");
        height=switch(leafType) {
            case "minecraft:blob_foliage_placer","minecraft:bush_foliage_placer","minecraft:fancy_foliage_placer",
                    "minecraft:jungle_foliage_placer" -> required(fo,"height",0,16);
            default -> 0;
        };
        spreadAttempts=leafType.equals("minecraft:random_spread_foliage_placer")?required(fo,"leaf_placement_attempts",0,256):0;
        canopyHeight=spruce?CarverProviders.integer(fo.get("trunk_height"),0,24).sample():
                pine?CarverProviders.integer(fo.get("height"),0,24).sample():
                leafType.equals("minecraft:mega_pine_foliage_placer")?CarverProviders.integer(fo.get("crown_height"),0,24).sample():
                leafType.equals("minecraft:random_spread_foliage_placer")?CarverProviders.integer(fo.get("foliage_height"),1,512).sample():
                leafType.equals("minecraft:cherry_foliage_placer")?CarverProviders.integer(fo.get("height"),4,16).sample():
                leafType.equals("minecraft:poplar_foliage_placer")?CarverProviders.integer(fo.get("height"),5,16).sample():null;
        radius=CarverProviders.integer(fo.get("radius"),0,16).sample();
        offset=CarverProviders.integer(fo.get("offset"),0,16).sample();
        limit=num(size,"limit",0,three?80:81,1); upperLimit=three?num(size,"upper_limit",0,80,1):0;
        lower=num(size,"lower_size",0,16,0); upper=num(size,"upper_size",0,16,1); middle=three?num(size,"middle_size",0,16,1):0;
        clipped=num(size,"min_clipped_height",0,80,81);
        ignoreVines=Boolean.TRUE.equals(raw.get("ignore_vines"));
        replaces=Set.copyOf(facts.resolve("block","#minecraft:replaceable_by_trees"));
        trunkThrough=trunkType.equals("minecraft:upwards_branching_trunk_placer")
                ?Set.copyOf(facts.resolve("block",tr.get("can_grow_through"))):Set.of();
        logs=Set.copyOf(facts.resolve("block","#minecraft:logs"));
        leavesTag=Set.copyOf(facts.resolve("block","#minecraft:leaves"));
        decorators=TreeDecorators.read(raw.get("decorators"),providers,facts);
        mossPatch=decorators.stream().anyMatch(TreeDecorators.PaleMoss.class::isInstance)?readMossPatch.get():null;
    }

    private void validateTrunk(Map<?,?> tr) {
        switch(trunkType) {
            case "minecraft:bending_trunk_placer" -> {
                num(tr,"min_height_for_leaves",1,Integer.MAX_VALUE,1);
                CarverProviders.integer(tr.get("bend_length"),1,64);
            }
            case "minecraft:upwards_branching_trunk_placer" -> {
                CarverProviders.integer(tr.get("extra_branch_steps"),1,Integer.MAX_VALUE);
                CarverProviders.integer(tr.get("extra_branch_length"),0,Integer.MAX_VALUE);
                TreeDecorators.chance(tr,"place_branch_per_log_probability");
            }
            case "minecraft:cherry_trunk_placer" -> {
                CarverProviders.integer(tr.get("branch_count"),1,3);
                CarverProviders.integer(tr.get("branch_horizontal_length"),2,16);
                CarverProviders.integer(tr.get("branch_end_offset_from_top"),-16,16);
                var range=SurfaceAssets.map(tr.get("branch_start_offset_from_top"));
                int lo=required(range,"min_inclusive",-16,0),hi=required(range,"max_inclusive",-16,0);
                if(hi<=lo)throw new IllegalArgumentException("cherry branch starts require at least two offsets");
            }
            case "minecraft:poplar_trunk_placer" -> {
                CarverProviders.integer(tr.get("trunk_height_above_branches"),0,8);
                CarverProviders.integer(tr.get("branch_amount"),1,4);
            }
            default -> { }
        }
    }

    record RecordedGrowth(boolean lists,List<Pos> trunks,List<Pos> foliage){}
    boolean place(FeatureRegion world,WorldgenRandom random,Pos p){return place(world,random,p,null);}
    /** In-process source witness. The ordinary path supplies no observer and
     * never copies the tracking data; an observer receives immutable rows. */
    boolean place(FeatureRegion world,WorldgenRandom random,Pos p,java.util.function.Consumer<RecordedGrowth> observer) {
        int wanted=base+random.nextInt(randA+1)+random.nextInt(randB+1);
        int crown=spruce?Math.max(4,wanted-canopyHeight.draw(random)):canopyHeight!=null?canopyHeight.draw(random):
                leafType.equals("minecraft:dark_oak_foliage_placer")?4:height;
        int spread=radius.draw(random)+(pine?random.nextInt(Math.max(1,wanted-crown+1)):0);
        long trunkY=(long)p.y()+(roots==null?0:roots.offset(random));
        if(Math.min(p.y(),trunkY)<(long)world.level().minY()+1
                ||Math.max(p.y(),trunkY)+wanted+1>world.level().topExclusive()) return false;
        var trunkOrigin=new Pos(p.x(),(int)trunkY,p.z());
        int fit=free(world,trunkOrigin,wanted);
        if(fit<wanted&&fit<clipped) return false;
        Set<Pos> rootBlocks=roots==null?Set.of():new HashSet<>();
        if(roots!=null&&!roots.place(world,random,p,trunkOrigin,replaces,rootBlocks))return false;
        p=trunkOrigin;
        // Native Grow.use_lists is chosen before the first trunk/foliage
        // write, only where no decorator or hanging-Cherry lookup needs sets.
        boolean lists=authoredStock&&roots==null&&decorators.isEmpty()&&!leafType.equals("minecraft:cherry_foliage_placer")
                &&world.stockDetachedTreeTracking();
        Collection<Pos> trunks=lists?new TreeGrowPositions.Trunks():new HashSet<>();
        Collection<Pos> leaves=lists?new ArrayList<>():new HashSet<>();
        Set<Pos> decorations=decorators.isEmpty()?Set.of():new HashSet<>();
        var ground=p.move(0,-1,0);
        if(!trunkType.equals("minecraft:bending_trunk_placer")&&!trunkType.equals("minecraft:upwards_branching_trunk_placer"))
            set(world,trunks,ground,soil.get(world,random,ground));
        boolean giant=trunkType.equals("minecraft:giant_trunk_placer")||trunkType.equals("minecraft:mega_jungle_trunk_placer")
                ||trunkType.equals("minecraft:dark_oak_trunk_placer");
        if(giant)for(int[] at:new int[][]{{1,0},{0,1},{1,1}}) {
            Pos q=ground.move(at[0],0,at[1]);set(world,trunks,q,soil.get(world,random,q));
        }
        List<Crown> attachments;
        if(fancyTrunk) attachments=fancy(world,random,p,fit,trunks).stream().map(a->new Crown(a,0)).toList();
        else if(forking) attachments=fork(world,random,p,fit,trunks);
        else if(!trunkType.equals("minecraft:straight_trunk_placer")) attachments=otherTrunk(world,random,p,fit,trunks);
        else {
            for(int y=0;y<fit;y++) putLog(world,random,p.move(0,y,0),trunks,null);
            attachments=List.of(new Crown(p.move(0,fit,0),0));
        }
        for(var attachment:attachments)
            crown(world,random,attachment.anchor,leaves,attachment,spread,offset.draw(random),crown);
        if(observer!=null)observer.accept(new RecordedGrowth(lists,List.copyOf(trunks),List.copyOf(leaves)));
        if(trunks.isEmpty()&&leaves.isEmpty()) return false;
        if(!decorators.isEmpty()) {
            List<Pos> logs=byHeight(trunks),foliage=byHeight(leaves),roots=byHeight(rootBlocks);
            for(var decorator:decorators)
                TreeDecorators.place(decorator,world,random,logs,foliage,roots,decorations,mossPatch);
        }
        finish(world,trunks,leaves,rootBlocks,decorations);
        return true;
    }

    static List<Pos> byHeight(Set<Pos> positions) {return byHeight((Collection<Pos>)positions);}
    private static List<Pos> byHeight(Collection<Pos> positions) {
        if(positions.size()<2)return List.copyOf(positions);
        int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
        for(var p:positions){low=Math.min(low,p.y());high=Math.max(high,p.y());}
        long span=(long)high-low+1;
        if(span>4096) {
            var sorted=new ArrayList<>(positions);
            sorted.sort(Comparator.comparingInt(Pos::y));
            return sorted;
        }
        int[] offsets=new int[(int)span];
        for(var p:positions)offsets[p.y()-low]++;
        int total=0;
        for(int i=0;i<offsets.length;i++) {
            int count=offsets[i];offsets[i]=total;total+=count;
        }
        var sorted=new Pos[positions.size()];
        for(var p:positions)sorted[offsets[p.y()-low]++]=p;
        return java.util.Arrays.asList(sorted);
    }

    private boolean leafAt(FeatureRegion w,WorldgenRandom r,Pos p,Collection<Pos> leaves) {
        int old=w.state(p);
        if(value(old,"persistent","true")||!valid(old))return false;
        int result=leaf.state(w,r,p);
        int wet=FeatureFacts.property(result,"waterlogged",w.facts().fluid(old)==1&&w.facts().fluidSource(old)?"true":"false");
        set(w,leaves,p,wet>=0?wet:result);
        return true;
    }
    private void row(FeatureRegion w,WorldgenRandom r,Pos p,Collection<Pos> leaves,int radius,int y,boolean twice) {
        int extra=twice?1:0;
        for(int x=-radius;x<=radius+extra;x++)for(int z=-radius;z<=radius+extra;z++) {
            int dx=twice?Math.min(Math.abs(x),Math.abs(x-1)):Math.abs(x);
            int dz=twice?Math.min(Math.abs(z),Math.abs(z-1)):Math.abs(z);
            boolean skip=switch(leafType) {
                case "minecraft:jungle_foliage_placer","minecraft:mega_pine_foliage_placer" -> dx+dz>=7||dx*dx+dz*dz>radius*radius;
                case "minecraft:dark_oak_foliage_placer" -> (y==-1&&!twice&&dx==radius&&dz==radius)
                        ||(y==1&&dx+dz>radius*2-2)
                        ||(y==0&&twice&&(x==-radius||x>=radius)&&(z==-radius||z>=radius));
                case "minecraft:cherry_foliage_placer" -> {
                    float wide=TreeDecorators.chance(leafConfig,"wide_bottom_layer_hole_chance");
                    float corner=TreeDecorators.chance(leafConfig,"corner_hole_chance");
                    if(y==-1&&(dx==radius||dz==radius)&&r.nextFloat()<wide)yield true;
                    boolean cornerPos=dx==radius&&dz==radius;
                    yield radius>2?cornerPos||(dx+dz>radius*2-2&&r.nextFloat()<corner)
                            :cornerPos&&r.nextFloat()<corner;
                }
                case "minecraft:blob_foliage_placer" -> dx==radius&&dz==radius&&(r.nextInt(2)==0||y==0);
                case "minecraft:bush_foliage_placer" -> dx==radius&&dz==radius&&r.nextInt(2)==0;
                case "minecraft:fancy_foliage_placer" -> (dx+.5f)*(dx+.5f)+(dz+.5f)*(dz+.5f)>radius*radius;
                case "minecraft:spruce_foliage_placer","minecraft:pine_foliage_placer" -> dx==radius&&dz==radius&&radius>0;
                case "minecraft:acacia_foliage_placer" -> y==0?(dx>1||dz>1)&&dx!=0&&dz!=0:dx==radius&&dz==radius&&radius>0;
                default -> false;
            };
            if(!skip)leafAt(w,r,p.move(x,y,z),leaves);
        }
    }
    private void crown(FeatureRegion w,WorldgenRandom r,Pos p,Collection<Pos> leaves,Crown a,int radius,int offset,int height) {
        int rad=radius+a.extra;boolean twice=a.doubleTrunk;
        switch(leafType) {
            case "minecraft:jungle_foliage_placer" -> {
                int h=(twice?height:1+r.nextInt(2));
                for(int y=offset;y>=offset-h;y--)row(w,r,p,leaves,rad+1-y,y,twice);
            }
            case "minecraft:dark_oak_foliage_placer" -> {
                var base=p.move(0,offset,0);
                row(w,r,base,leaves,radius+2,-1,twice);
                if(twice) {
                    row(w,r,base,leaves,radius+3,0,true);
                    row(w,r,base,leaves,radius+2,1,true);
                    if(r.nextBoolean())row(w,r,base,leaves,radius,2,true);
                } else row(w,r,base,leaves,radius+1,0,false);
            }
            case "minecraft:acacia_foliage_placer" -> {
                var base=p.move(0,offset,0);
                row(w,r,base,leaves,rad,-1-height,twice);
                row(w,r,base,leaves,radius-1,-height,twice);
                row(w,r,base,leaves,rad-1,0,twice);
            }
            case "minecraft:spruce_foliage_placer" -> {
                int size=r.nextInt(2),limit=1,reset=0;
                for(int y=offset;y>=-height;y--) {
                    row(w,r,p,leaves,size,y,twice);
                    if(size>=limit) { size=reset;reset=1;limit=Math.min(limit+1,rad); }
                    else size++;
                }
            }
            case "minecraft:pine_foliage_placer" -> {
                for(int y=offset,size=0;y>=offset-height;y--) {
                    row(w,r,p,leaves,size,y,twice);
                    if(size>=1&&y==offset-height+1)size--;
                    else if(size<rad)size++;
                }
            }
            case "minecraft:mega_pine_foliage_placer" -> {
                int prev=0;
                for(int y=-height+offset;y<=offset;y++) {
                    int yo=-y,smooth=rad+(int)Math.floor((float)yo/(float)height*3.5f);
                    int jagged=yo>0&&smooth==prev&&((p.y()+y)&1)==0?smooth+1:smooth;
                    row(w,r,p,leaves,jagged,y,twice);prev=smooth;
                }
            }
            case "minecraft:random_spread_foliage_placer" -> {
                if(spreadAttempts>0&&radius==0)throw new EmptySpread();
                for(int i=0;i<spreadAttempts;i++) {
                    int x=r.nextInt(radius)-r.nextInt(radius),y=r.nextInt(height)-r.nextInt(height),z=r.nextInt(radius)-r.nextInt(radius);
                    leafAt(w,r,p.move(x,y,z),leaves);
                }
            }
            case "minecraft:cherry_foliage_placer" -> {
                int n=rad-1;var base=p.move(0,offset,0);
                row(w,r,base,leaves,n-2,height-3,twice);
                row(w,r,base,leaves,n-1,height-4,twice);
                for(int y=height-5;y>=0;y--)row(w,r,base,leaves,n,y,twice);
                hangingRow(w,r,base,leaves,n,-1,twice);
                hangingRow(w,r,base,leaves,n-1,-2,twice);
            }
            case "minecraft:poplar_foliage_placer" -> {
                int n=rad-1;boolean flip=r.nextBoolean();Pos base=p.move(0,offset,0);
                poplarRow(w,r,base,leaves,n-2,height-1,twice,height,flip);
                poplarRow(w,r,base,leaves,n-1,height-2,twice,height,flip);
                poplarRow(w,r,base,leaves,n-1,height-3,twice,height,flip);
                for(int y=height-4;y>=1;y--)poplarRow(w,r,base,leaves,n,y,twice,height,flip);
                poplarLogs(w,r,base,leaves,n,height-4,twice,height,flip);
                poplarRow(w,r,base,leaves,n-1,0,twice,height,flip);
                poplarRow(w,r,base,leaves,Math.min(2,Math.max(1,n-2)),-1,twice,height,flip);
            }
            default -> {
                for(int y=offset;y>=offset-height;y--) {
                    int n=switch(leafType) {
                        case "minecraft:blob_foliage_placer" -> Math.max(0,rad-1-y/2);
                        case "minecraft:bush_foliage_placer" -> rad-1-y;
                        case "minecraft:fancy_foliage_placer" -> radius+(y!=offset&&y!=offset-height?1:0);
                        default -> rad;
                    };
                    row(w,r,p,leaves,n,y,twice);
                }
            }
        }
    }
    private void hangingRow(FeatureRegion w,WorldgenRandom r,Pos p,Collection<Pos> leaves,int radius,int y,boolean twice) {
        row(w,r,p,leaves,radius,y,twice);
        float chance=TreeDecorators.chance(leafConfig,"hanging_leaves_chance"),
                extension=TreeDecorators.chance(leafConfig,"hanging_leaves_extension_chance");
        int extra=twice?1:0;
        int[] sides={2,5,3,4};
        for(int along:sides) {
            int edge=switch(along){case 2->5;case 5->3;case 3->4;default->2;};
            int distance=edge==3||edge==5?radius+extra:radius;
            Pos q=step(step(p,edge,distance),opposite(along),radius).move(0,y-1,0);
            for(int i=-radius;i<radius+extra;i++,q=step(q,along,1)) {
                if(leaves.contains(q.move(0,1,0))&&extension(w,r,p,q,chance,leaves))
                    extension(w,r,p,q.move(0,-1,0),extension,leaves);
            }
        }
    }
    private boolean extension(FeatureRegion w,WorldgenRandom r,Pos center,Pos p,float chance,Collection<Pos> leaves) {
        if(Math.abs(center.x()-p.x())+Math.abs(center.y()-1-p.y())+Math.abs(center.z()-p.z())>=7||r.nextFloat()>chance)return false;
        return leafAt(w,r,p,leaves);
    }
    private static int rhombusCut(int x,int z,int radius,boolean partial,boolean flip) {
        boolean small=flip?(x>0&&z>0||z<0&&x<0):(x>0&&z<0||z>0&&x<0);
        return small?radius-1:partial?radius+1:radius;
    }
    private void poplarRow(FeatureRegion w,WorldgenRandom r,Pos p,Collection<Pos> leaves,int radius,int y,boolean twice,int height,boolean flip) {
        boolean partial=y==height-1||y==height-2;
        float hole=TreeDecorators.chance(leafConfig,"side_hole_chance");
        for(int x=-radius;x<=radius+(twice?1:0);x++)for(int z=-radius;z<=radius+(twice?1:0);z++) {
            int ax=Math.abs(x),az=Math.abs(z),cut=rhombusCut(x,z,radius,partial,flip);
            if(partial&&(ax==radius||az==radius))continue;
            int removal=r.nextFloat()<=hole?1:0;
            if(ax+az<=radius*2-cut-removal)leafAt(w,r,p.move(x,y,z),leaves);
        }
    }
    private void poplarLogs(FeatureRegion w,WorldgenRandom r,Pos p,Collection<Pos> leaves,int radius,int y,boolean twice,int height,boolean flip) {
        boolean partial=y==height-1||y==height-2;
        for(int x=-radius;x<=radius+(twice?1:0);x++)for(int z=-radius;z<=radius+(twice?1:0);z++) {
            int ax=Math.abs(x),az=Math.abs(z),cut=rhombusCut(x,z,radius,partial,flip);
            if(ax+az>radius*2-cut-2||!(az==0&&radius-ax>=4||ax==0&&radius-az>=4))continue;
            Pos q=p.move(x,y,z);int expected=leaf.state(w,r,q);
            if(w.state(q)==expected) {
                int s=trunk.state(w,r,q),axis=FeatureFacts.property(s,"axis",az==0?"x":"z");
                set(w,leaves,q,axis<0?s:axis);
            }
        }
    }

    private record Crown(Pos anchor,int extra,boolean doubleTrunk) {
        Crown(Pos anchor,int extra){this(anchor,extra,false);}
    }
    private record Attachment(Pos foliage,int base) {}
    private static final int[] HORIZONTAL={2,5,3,4};

    private static Pos step(Pos p,int direction,int n) {
        int[] d=NetherDecoration.SIDES[direction];
        return p.move(d[0]*n,d[1]*n,d[2]*n);
    }
    private static int opposite(int d){return d^1;}
    private static int draw(Map<?,?> m,String key,int min,int max,WorldgenRandom r) {
        return CarverProviders.integer(m.get(key),min,max).sample().draw(r);
    }
    private boolean log(FeatureRegion w,WorldgenRandom r,Pos p,Collection<Pos> trunks,String axis) {
        if(!validTrunk(w.state(p)))return false;
        putLog(w,r,p,trunks,axis);return true;
    }
    private List<Crown> otherTrunk(FeatureRegion w,WorldgenRandom r,Pos p,int h,Collection<Pos> trunks) {
        var out=new ArrayList<Crown>();
        if(trunkType.equals("minecraft:giant_trunk_placer")||trunkType.equals("minecraft:mega_jungle_trunk_placer")) {
            for(int y=0;y<h;y++) {
                log(w,r,p.move(0,y,0),trunks,null);
                if(y<h-1)for(int[] q:new int[][]{{1,0},{1,1},{0,1}})
                    log(w,r,p.move(q[0],y,q[1]),trunks,null);
            }
            out.add(new Crown(p.move(0,h,0),0,true));
            if(trunkType.equals("minecraft:mega_jungle_trunk_placer")) {
                for(int branch=h-2-r.nextInt(4);branch>h/2;branch-=2+r.nextInt(4)) {
                    float angle=r.nextFloat()*6.2831855f;
                    int x=0,z=0;
                    for(int b=0;b<5;b++) {
                        x=(int)(1.5f+CarvingGeometry.cos(angle)*b);z=(int)(1.5f+CarvingGeometry.sin(angle)*b);
                        log(w,r,p.move(x,branch-3+b/2,z),trunks,null);
                    }
                    out.add(new Crown(p.move(x,branch,z),-2));
                }
            }
        } else if(trunkType.equals("minecraft:dark_oak_trunk_placer")) {
            int d=HORIZONTAL[r.nextInt(4)],leanHeight=h-r.nextInt(4),steps=2-r.nextInt(3);
            Pos column=p;
            for(int y=0;y<h;y++) {
                if(y>=leanHeight&&steps>0){column=step(column,d,1);steps--;}
                Pos q=column.move(0,y,0);int s=w.state(q);
                if(PROPERTIES.air(s)||leavesTag.contains(FeatureFacts.block(s)))for(int[] off:new int[][]{{0,0},{1,0},{0,1},{1,1}})
                    log(w,r,q.move(off[0],0,off[1]),trunks,null);
            }
            int top=p.y()+h-1;
            out.add(new Crown(new Pos(column.x(),top,column.z()),0,true));
            for(int x=-1;x<3;x++)for(int z=-1;z<3;z++)if((x<0||x>1||z<0||z>1)&&r.nextInt(3)==0) {
                int len=r.nextInt(3)+2;
                for(int y=0;y<len;y++)log(w,r,new Pos(p.x()+x,top-y-1,p.z()+z),trunks,null);
                out.add(new Crown(new Pos(p.x()+x,top,p.z()+z),0));
            }
        } else if(trunkType.equals("minecraft:bending_trunk_placer")) {
            int d=HORIZONTAL[r.nextInt(4)],min=num(trunkConfig,"min_height_for_leaves",1,Integer.MAX_VALUE,1);
            Pos ground=p.move(0,-1,0);set(w,trunks,ground,soil.get(w,r,ground));
            Pos q=p;int y=p.y();
            for(int i=0;i<h;i++,y++) {
                if(i+1>=h-1+r.nextInt(2))q=step(q,d,1);
                Pos at=new Pos(q.x(),y,q.z());log(w,r,at,trunks,null);
                if(i>=min)out.add(new Crown(at,0));
            }
            int length=draw(trunkConfig,"bend_length",1,64,r);
            for(int i=0;i<=length;i++) {
                Pos at=new Pos(q.x(),y,q.z());log(w,r,at,trunks,null);out.add(new Crown(at,0));q=step(q,d,1);
            }
        } else if(trunkType.equals("minecraft:upwards_branching_trunk_placer")) {
            float chance=TreeDecorators.chance(trunkConfig,"place_branch_per_log_probability");
            for(int i=0;i<h;i++) {
                Pos at=p.move(0,i,0);
                if(log(w,r,at,trunks,null)&&i<h-1&&r.nextFloat()<chance) {
                    int d=HORIZONTAL[r.nextInt(4)],len=draw(trunkConfig,"extra_branch_length",0,2147483647,r);
                    int index=Math.max(0,len-draw(trunkConfig,"extra_branch_length",0,2147483647,r)-1);
                    int left=draw(trunkConfig,"extra_branch_steps",1,2147483647,r),along=i;
                    Pos q=at;
                    while(index<h&&left-->0) {
                        if(index>=1) {
                            q=step(q,d,1);q=new Pos(q.x(),at.y()+index,q.z());along=i+index;
                            if(log(w,r,q,trunks,null))along++;
                            out.add(new Crown(q,0));
                        }
                        index++;
                    }
                    if(along-i>1){out.add(new Crown(new Pos(q.x(),p.y()+along,q.z()),0));out.add(new Crown(new Pos(q.x(),p.y()+along-2,q.z()),0));}
                }
                if(i==h-1)out.add(new Crown(at.move(0,1,0),0));
            }
        } else if(trunkType.equals("minecraft:cherry_trunk_placer")) {
            var range=SurfaceAssets.map(trunkConfig.get("branch_start_offset_from_top"));
            int lo=SurfaceAssets.i(range.get("min_inclusive")),hi=SurfaceAssets.i(range.get("max_inclusive"));
            int first=Math.max(0,h-1+r.nextIntBetween(lo,hi)),second=Math.max(0,h-1+r.nextIntBetween(lo,hi-1));
            if(second>=first)second++;
            int count=draw(trunkConfig,"branch_count",1,3,r);
            int trunk=count==3?h:count>=2?Math.max(first,second)+1:first+1;
            for(int i=0;i<trunk;i++)log(w,r,p.move(0,i,0),trunks,null);
            if(count==3)out.add(new Crown(p.move(0,trunk,0),0));
            int d=HORIZONTAL[r.nextInt(4)];
            out.add(cherryBranch(w,r,p,h,first,d,first<trunk-1,trunks));
            if(count>=2)out.add(cherryBranch(w,r,p,h,second,opposite(d),second<trunk-1,trunks));
        } else if(trunkType.equals("minecraft:poplar_trunk_placer")) {
            int branch=h-draw(trunkConfig,"trunk_height_above_branches",0,8,r);
            for(int i=0;i<h;i++) {
                log(w,r,p.move(0,i,0),trunks,null);
                var dirs=new ArrayList<>(List.of(0,1,2,3,4,5));
                for(int j=dirs.size();j>1;j--)java.util.Collections.swap(dirs,j-1,r.nextInt(j));
                dirs.removeIf(x->x<2);
                if(i==branch-1) {
                    int n=draw(trunkConfig,"branch_amount",1,4,r);
                    for(int j=0;j<n;j++) {
                        int d=dirs.get(j);log(w,r,step(p.move(0,i,0),d,1),trunks,d<4?"z":"x");
                    }
                }
            }
            out.add(new Crown(p.move(0,branch,0),0));
        }
        return out;
    }
    private Crown cherryBranch(FeatureRegion w,WorldgenRandom r,Pos p,int h,int start,int d,boolean continues,Collection<Pos> logs) {
        int end=h-1+draw(trunkConfig,"branch_end_offset_from_top",-16,16,r);
        boolean away=continues||end<start;
        int distance=draw(trunkConfig,"branch_horizontal_length",2,16,r)+(away?1:0);
        Pos target=step(p.move(0,end,0),d,distance),q=p.move(0,start,0);
        String axis=d<4?"z":"x";
        for(int i=0;i<(away?2:1);i++){q=step(q,d,1);log(w,r,q,logs,axis);}
        int vertical=target.y()>q.y()?1:-1;
        while(!q.equals(target)) {
            int dy=Math.abs(target.y()-q.y()),dist=dy+Math.abs(target.x()-q.x())+Math.abs(target.z()-q.z());
            boolean up=r.nextFloat()<(float)dy/dist;
            q=up?q.move(0,vertical,0):step(q,d,1);
            log(w,r,q,logs,up?null:axis);
        }
        return new Crown(target.move(0,1,0),0);
    }
    private List<Crown> fork(FeatureRegion world,WorldgenRandom random,Pos origin,int height,Collection<Pos> trunks) {
        var crowns=new ArrayList<Crown>();
        int lean=HORIZONTAL[random.nextInt(4)],leanHeight=height-random.nextInt(4)-1,bends=3-random.nextInt(3);
        int[] step=NetherDecoration.SIDES[lean];
        Pos offset=origin,top=null;
        for(int y=0;y<height;y++) {
            if(y>=leanHeight&&bends>0) { offset=NetherDecoration.moved(offset,step); bends--; }
            var pos=offset.move(0,y,0);
            if(valid(world.state(pos))) {
                putLog(world,random,pos,trunks,null);
                top=pos.move(0,1,0);
            }
        }
        if(top!=null) crowns.add(new Crown(new Pos(offset.x(),top.y(),offset.z()),1));
        int branch=HORIZONTAL[random.nextInt(4)];
        if(branch!=lean) {
            int y=leanHeight-random.nextInt(2)-1,count=1+random.nextInt(3);
            offset=origin; top=null; step=NetherDecoration.SIDES[branch];
            for(;y<height&&count>0;y++,count--) if(y>=1) {
                offset=NetherDecoration.moved(offset,step);
                var pos=offset.move(0,y,0);
                if(valid(world.state(pos))) {
                    putLog(world,random,pos,trunks,null);
                    top=pos.move(0,1,0);
                }
            }
            if(top!=null) crowns.add(new Crown(new Pos(offset.x(),top.y(),offset.z()),0));
        }
        return crowns;
    }

    private List<Pos> fancy(FeatureRegion world,WorldgenRandom random,Pos p,int clipped,Collection<Pos> trunks) {
        int computed=clipped+2,trunkHeight=(int)Math.floor((double)computed*.618),trunkTop=p.y()+trunkHeight;
        double ratio=(double)computed/13.0;
        int clusters=Math.min(1,(int)Math.floor(1.382+ratio*ratio));
        var foliages=new ArrayList<Attachment>();
        int relativeY=computed-5;
        foliages.add(new Attachment(p.move(0,relativeY,0),trunkTop));
        for(;relativeY>=0;relativeY--) {
            float shape=shape(computed,relativeY);
            if(shape<0f) continue;
            for(int i=0;i<clusters;i++) {
                double radius=(double)shape*((double)random.nextFloat()+.328);
                double angle=(double)(random.nextFloat()*2f)*Math.PI;
                int x=(int)Math.floor(radius*Math.sin(angle)+.5),z=(int)Math.floor(radius*Math.cos(angle)+.5);
                var at=p.move(x,relativeY-1,z);
                if(!limb(world,random,at,at.move(0,5,0),trunks,false)) continue;
                double branch=(double)at.y()-Math.sqrt(x*x+z*z)*.381;
                int by=branch>trunkTop?trunkTop:(int)branch;
                var begin=new Pos(p.x(),by,p.z());
                if(limb(world,random,begin,at,trunks,false)) foliages.add(new Attachment(at,by));
            }
        }
        limb(world,random,p,p.move(0,trunkHeight,0),trunks,true);
        var finished=new ArrayList<Pos>();
        for(var c:foliages) {
            if((double)(c.base-p.y())<(double)computed*.2) continue;
            var begin=new Pos(p.x(),c.base,p.z());
            if(!begin.equals(c.foliage)) limb(world,random,begin,c.foliage,trunks,true);
            finished.add(c.foliage);
        }
        return finished;
    }

    private boolean limb(FeatureRegion world,WorldgenRandom random,Pos a,Pos end,Collection<Pos> trunks,boolean place) {
        if(!place&&a.equals(end)) return true;
        int dx=end.x()-a.x(),dy=end.y()-a.y(),dz=end.z()-a.z();
        int steps=Math.max(Math.abs(dx),Math.max(Math.abs(dy),Math.abs(dz)));
        float x=(float)dx/steps,y=(float)dy/steps,z=(float)dz/steps;
        for(int i=0;i<=steps;i++) {
            int rx=(int)Math.floor(.5f+(float)i*x),ry=(int)Math.floor(.5f+(float)i*y),rz=(int)Math.floor(.5f+(float)i*z);
            var at=a.move(rx,ry,rz);
            if(place) {
                int nx=Math.abs(rx),nz=Math.abs(rz);
                putLog(world,random,at,trunks,nx+nz==0?"y":nx>=nz?"x":"z");
            } else {
                int state=world.state(at);
                if(!valid(state)&&!logs.contains(FeatureFacts.block(state))) return false;
            }
        }
        return true;
    }

    private static float shape(int height,int y) {
        if((float)y<(float)height*.3f) return -1f;
        float radius=(float)height/2f,adjacent=radius-(float)y;
        if(adjacent==0f) return radius*.5f;
        if(Math.abs(adjacent)>=radius) return 0f;
        return (float)Math.sqrt(radius*radius-adjacent*adjacent)*.5f;
    }

    private void putLog(FeatureRegion world,WorldgenRandom random,Pos at,Collection<Pos> positions,String axis) {
        if(!validTrunk(world.state(at))) return;
        int result=trunk.state(world,random,at);
        int change=axis==null?-1:FeatureFacts.property(result,"axis",axis);
        set(world,positions,at,change<0?result:change);
    }

    private int free(FeatureRegion world,Pos p,int height) {
        for(int y=0;y<=height+1;y++) {
            int width=y<limit?lower:!three||y>=height-upperLimit?upper:middle;
            for(int x=-width;x<=width;x++) for(int z=-width;z<=width;z++) {
                int state=world.state(p.move(x,y,z)); String block=FeatureFacts.block(state);
                if((!validTrunk(state)&&!logs.contains(block))||(!ignoreVines&&block.equals("minecraft:vine"))) return y-2;
            }
        }
        return height;
    }

    static void beehive(FeatureRegion world,WorldgenRandom random,float chance,List<Pos> trunks,List<Pos> leaves,Set<Pos> decorated) {
        if(trunks.isEmpty()||random.nextFloat()>=chance) return;
        int base=trunks.getFirst().y(),height=leaves.isEmpty()
            ?Math.min(base+1+random.nextInt(3),trunks.getLast().y())
            :Math.max(leaves.getFirst().y()-1,base+1);
        var possible=new ArrayList<Pos>();
        for(var log:trunks) if(log.y()==height) {
            possible.add(log.move(1,0,0)); possible.add(log.move(0,0,1)); possible.add(log.move(-1,0,0));
        }
        for(int i=possible.size();i>1;i--) java.util.Collections.swap(possible,i-1,random.nextInt(i));
        for(var at:possible) if(NetherDecoration.air(world,at)&&NetherDecoration.air(world,at.move(0,0,1))) {
            int nest=SurfaceAssets.state("minecraft:bee_nest");
            set(world,decorated,at,FeatureFacts.property(nest,"facing","south"));
            if(world.blockEntity(at,"minecraft:bee_nest")) {
                int n=2+random.nextInt(2); int[] occupants=new int[n];
                for(int i=0;i<n;i++) occupants[i]=random.nextInt(599);
                world.bees(at,occupants);
            }
            return;
        }
    }

    private void finish(FeatureRegion world,Collection<Pos> trunks,Collection<Pos> leaves,Set<Pos> roots,Set<Pos> decorations) {
        var shape=TreeVoxelShape.bounded(List.of(trunks,leaves,roots,decorations));
        if(shape==null){world.sparseLiveTree();finishSparse(world,TreeGrowPositions.legacySet(trunks),TreeGrowPositions.legacySet(leaves),roots,decorations);return;}
        // Native TreeFeature.finish starts with trunks, decorations and
        // roots full, but leaves are not full until distance propagation.
        for(var p:trunks)shape.fill(p);
        for(var p:roots)shape.fill(p);
        for(var p:decorations)shape.fill(p);
        var current=new ArrayList<>(trunks);var next=new ArrayList<Pos>();
        for(int distance=1;distance<7&&!current.isEmpty();distance++){
            for(int i=current.size()-1;i>=0;i--){
                var pos=current.get(i);
                for(var d:NetherDecoration.SIDES){
                    int x=pos.x()+d[0],y=pos.y()+d[1],z=pos.z()+d[2];
                    if(!shape.inside(x,y,z)||shape.occupied(x,y,z))continue;
                    var at=new Pos(x,y,z);
                    int state=world.state(at),prior=world.facts().optionalLeafDistance(state);
                    if(prior>=distance){
                        int translated=world.facts().withLeafDistance(state,distance);
                        if(translated>=0)world.set(at,translated,FLAGS);
                        shape.fill(x,y,z);
                        if(distance+1<7)next.add(at);
                    }
                }
            }
            current.clear();var swap=current;current=next;next=swap;
        }
        for(var p:leaves)shape.fill(p);
        if(!world.deferTreeEdges(shape))shape.faces(StockTemplateJoins.treeEdges(world)::face);
    }

    /** Retain the existing safe path for unusual detached oversized
     * shapes instead of imposing an allocation or admission change. */
    private void finishSparse(FeatureRegion world,Set<Pos> trunks,Set<Pos> leaves,Set<Pos> roots,Set<Pos> decorations) {
        var shape=new HashSet<>(trunks); shape.addAll(roots); shape.addAll(decorations);
        var extent=new HashSet<>(shape); extent.addAll(leaves);
        int minX=extent.stream().mapToInt(Pos::x).min().orElseThrow(),maxX=extent.stream().mapToInt(Pos::x).max().orElseThrow(),
            minY=extent.stream().mapToInt(Pos::y).min().orElseThrow(),maxY=extent.stream().mapToInt(Pos::y).max().orElseThrow(),
            minZ=extent.stream().mapToInt(Pos::z).min().orElseThrow(),maxZ=extent.stream().mapToInt(Pos::z).max().orElseThrow();
        var current=new ArrayList<>(trunks);var next=new ArrayList<Pos>();
        for(int distance=1;distance<7&&!current.isEmpty();distance++) {
            for(int i=current.size()-1;i>=0;i--) for(var d:NetherDecoration.SIDES) {
                var at=NetherDecoration.moved(current.get(i),d);
                if(at.x()<minX||at.x()>maxX||at.y()<minY||at.y()>maxY||at.z()<minZ||at.z()>maxZ||shape.contains(at)) continue;
                int s=world.state(at),prior=world.facts().optionalLeafDistance(s);
                if(prior>=distance) {
                    int translated=world.facts().withLeafDistance(s,distance);
                    if(translated>=0) world.set(at,translated,FLAGS);
                    shape.add(at);
                    if(distance+1<7) next.add(at);
                }
            }
            current.clear();var swap=current;current=next;next=swap;
        }
        shape.addAll(leaves);
        var edges=StockTemplateJoins.treeEdges(world);
        for(int x=minX;x<=maxX;x++) for(int y=minY;y<=maxY;y++) line(edges,shape,new Pos(x,y,minZ),3,maxZ-minZ+1);
        for(int z=minZ;z<=maxZ;z++) for(int x=minX;x<=maxX;x++) line(edges,shape,new Pos(x,minY,z),1,maxY-minY+1);
        for(int y=minY;y<=maxY;y++) for(int z=minZ;z<=maxZ;z++) line(edges,shape,new Pos(minX,y,z),5,maxX-minX+1);
    }

    private static void line(StockTemplateJoins edges,Set<Pos> shape,Pos first,int positive,int length) {
        boolean previous=false;
        var at=first; int[] step=NetherDecoration.SIDES[positive];
        for(int i=0;i<=length;i++,at=NetherDecoration.moved(at,step)) {
            boolean full=i<length&&shape.contains(at);
            if(!previous&&full) edges.face(at,positive^1);
            if(previous&&!full) edges.face(NetherDecoration.moved(at,NetherDecoration.SIDES[positive^1]),positive);
            previous=full;
        }
    }

    private boolean valid(int state) { return PROPERTIES.air(state)||replaces.contains(FeatureFacts.block(state)); }
    private boolean validTrunk(int state) { return valid(state)||trunkThrough.contains(FeatureFacts.block(state)); }
    private static boolean value(int state,String name,String value) { return FeatureFacts.property(state,name,value)==state; }

    private static void set(FeatureRegion world,java.util.Collection<Pos> positions,Pos at,int state) {
        if(state>=0) { positions.add(at); world.set(at,state,FLAGS); }
    }

    private static int num(Map<?,?> raw,String key,int min,int max,int fallback) {
        return raw.containsKey(key)?required(raw,key,min,max):fallback;
    }

    private static int required(Map<?,?> raw,String key,int min,int max) {
        int n=SurfaceAssets.i(raw.get(key));
        if(n<min||n>max) throw new IllegalArgumentException(key+" outside tree codec range");
        return n;
    }
    private static String kind(Map<?,?> raw) { return ClimateRouter.qualified(SurfaceAssets.text(raw.get("type"))); }
}
