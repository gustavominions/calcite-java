package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Straight and branching fancy trunks, blob/bush/fancy canopies, and optional bee-nest slice of detached tree placement. */
final class TreeDecoration {
    private static final int FLAGS=19;
    private static final String[] FACE={"down","up","north","south","west","east"};
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private final FeatureProviders.Provider trunk,soil,leaf;
    private final FeaturePredicates predicates;
    private final Set<String> replaces,logs,keepsLeaves,snow;
    private final Set<String> trunkThrough;
    private final int base,randA,randB,height,limit,upperLimit,lower,upper,middle,clipped;
    private final boolean bush,fancyCanopy,fancyTrunk,forking,acacia,spruce,pine,ignoreVines,three;
    private final String trunkType,leafType;
    private final Map<?,?> trunkConfig,leafConfig;
    private final MangroveRoots roots;
    private final CarverProviders.IntDraw radius,offset,canopyHeight;
    private final List<Map<?,?>> decorators;
    private final FeatureProviders providers;
    private final FeatureFacts facts;

    TreeDecoration(Map<?,?> raw,FeatureProviders providers,FeaturePredicates predicates,FeatureFacts facts) {
        this.predicates=predicates;this.providers=providers;this.facts=facts;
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
        bush=leafType.equals("minecraft:bush_foliage_placer");
        fancyCanopy=leafType.equals("minecraft:fancy_foliage_placer");
        fancyTrunk=trunkType.equals("minecraft:fancy_trunk_placer");
        forking=trunkType.equals("minecraft:forking_trunk_placer");
        acacia=leafType.equals("minecraft:acacia_foliage_placer");
        spruce=leafType.equals("minecraft:spruce_foliage_placer");
        pine=leafType.equals("minecraft:pine_foliage_placer");
        three=sizeType.equals("minecraft:three_layers_feature_size");
        trunk=providers.read(raw.get("trunk_provider")); soil=providers.read(raw.get("below_trunk_provider")); leaf=providers.read(raw.get("foliage_provider"));
        base=num(tr,"base_height",0,32,0); randA=num(tr,"height_rand_a",0,24,0); randB=num(tr,"height_rand_b",0,24,0);
        height=spruce||pine?0:fo.get("height") instanceof Number?num(fo,"height",0,16,0):0;
        canopyHeight=spruce?CarverProviders.integer(fo.get("trunk_height"),0,24).sample():
                pine?CarverProviders.integer(fo.get("height"),0,24).sample():
                leafType.equals("minecraft:mega_pine_foliage_placer")?CarverProviders.integer(fo.get("crown_height"),0,24).sample():
                leafType.equals("minecraft:random_spread_foliage_placer")?CarverProviders.integer(fo.get("foliage_height"),1,512).sample():
                leafType.equals("minecraft:cherry_foliage_placer")||leafType.equals("minecraft:poplar_foliage_placer")
                    ?CarverProviders.integer(fo.get("height"),4,16).sample():null;
        radius=CarverProviders.integer(fo.get("radius"),0,16).sample();
        offset=CarverProviders.integer(fo.get("offset"),0,16).sample();
        limit=num(size,"limit",0,three?80:81,1); upperLimit=num(size,"upper_limit",0,80,1);
        lower=num(size,"lower_size",0,16,0); upper=num(size,"upper_size",0,16,1); middle=num(size,"middle_size",0,16,1);
        clipped=num(size,"min_clipped_height",0,80,81);
        ignoreVines=Boolean.TRUE.equals(raw.get("ignore_vines"));
        replaces=Set.copyOf(facts.resolve("block","#minecraft:replaceable_by_trees"));
        trunkThrough=trunkType.equals("minecraft:upwards_branching_trunk_placer")
                ?Set.copyOf(facts.resolve("block",tr.get("can_grow_through"))):Set.of();
        logs=Set.copyOf(facts.resolve("block","#minecraft:logs"));
        keepsLeaves=Set.copyOf(facts.resolve("block","#minecraft:prevents_nearby_leaf_decay"));
        snow=Set.copyOf(facts.resolve("block","#minecraft:snow"));
        var parsed=new ArrayList<Map<?,?>>();
        for(var item:ClimateRouter.list(raw.get("decorators"))) {
            var dec=SurfaceAssets.map(item);
            TreeDecorators.validate(kind(dec));
            parsed.add(dec);
        }
        decorators=List.copyOf(parsed);
    }

    boolean place(FeatureRegion world,WorldgenRandom random,Pos p) {
        int wanted=base+random.nextInt(randA+1)+random.nextInt(randB+1);
        int crown=spruce?Math.max(4,wanted-canopyHeight.draw(random)):canopyHeight!=null?canopyHeight.draw(random):
                leafType.equals("minecraft:dark_oak_foliage_placer")?4:height;
        int spread=radius.draw(random)+(pine?random.nextInt(Math.max(1,wanted-crown+1)):0);
        Pos trunkOrigin=roots==null?p:p.move(0,roots.offset(random),0);
        if(Math.min(p.y(),trunkOrigin.y())<world.level().minY()+1
                ||Math.max(p.y(),trunkOrigin.y())+wanted+1>world.level().topExclusive()) return false;
        int fit=free(world,trunkOrigin,wanted);
        if(fit<wanted&&fit<clipped) return false;
        var rootBlocks=new HashSet<Pos>();
        if(roots!=null&&!roots.place(world,random,p,trunkOrigin,replaces,rootBlocks))return false;
        p=trunkOrigin;
        var trunks=new HashSet<Pos>(); var leaves=new HashSet<Pos>(); var decorations=new HashSet<Pos>();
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
        for(var attachment:attachments) {
            var anchor=attachment.anchor;
            int dy=offset.draw(random),spreadWithAttachment=spread+attachment.extra;
            if(attachment.doubleTrunk||Set.of("minecraft:jungle_foliage_placer","minecraft:mega_pine_foliage_placer",
                    "minecraft:random_spread_foliage_placer","minecraft:cherry_foliage_placer","minecraft:poplar_foliage_placer",
                    "minecraft:dark_oak_foliage_placer").contains(leafType)) {
                specialCrown(world,random,anchor,leaves,attachment,spread,dy,crown);
            } else if(acacia) {
                canopyRow(world,random,anchor.move(0,dy,0),leaves,spreadWithAttachment,-1);
                canopyRow(world,random,anchor.move(0,dy,0),leaves,spread-1,0);
                canopyRow(world,random,anchor.move(0,dy,0),leaves,spreadWithAttachment-1,0);
            } else if(spruce) {
                int row=random.nextInt(2),lum=1,low=0;
                for(int y=dy;y>=-crown;y--) {
                    canopyRow(world,random,anchor,leaves,row,y);
                    if(row>=lum) { row=low; low=1; lum=Math.min(lum+1,spreadWithAttachment); }
                    else row++;
                }
            } else if(pine) {
                for(int y=dy,row=0;y>=dy-crown;y--) {
                    canopyRow(world,random,anchor,leaves,row,y);
                    if(row>=1&&y==dy-crown+1) row--;
                    else if(row<spreadWithAttachment) row++;
                }
            } else for(int y=dy;y>=dy-crown;y--) {
                int row=fancyCanopy?spread+(y!=dy&&y!=dy-crown?1:0):bush?spreadWithAttachment-1-y:Math.max(0,spreadWithAttachment-1-y/2);
                canopyRow(world,random,anchor,leaves,row,y);
            }
        }
        if(trunks.isEmpty()&&leaves.isEmpty()) return false;
        if(!decorators.isEmpty()) {
            List<Pos> logs=byHeight(trunks),foliage=byHeight(leaves),roots=byHeight(rootBlocks);
            for(var decorator:decorators) {
                if(kind(decorator).equals("minecraft:beehive"))
                    beehive(world,random,TreeDecorators.chance(decorator,"probability"),logs,foliage,decorations);
                else TreeDecorators.place(decorator,providers,facts,world,random,logs,foliage,roots,decorations);
            }
        }
        finish(world,trunks,leaves,rootBlocks,decorations);
        return true;
    }

    private static List<Pos> byHeight(Set<Pos> positions) {
        var sorted=new ArrayList<>(positions);
        sorted.sort(Comparator.comparingInt(Pos::y));
        return sorted;
    }

    private void canopyRow(FeatureRegion world,WorldgenRandom random,Pos anchor,Set<Pos> leaves,int row,int y) {
        for(int x=-row;x<=row;x++) for(int z=-row;z<=row;z++) {
            if(fancyCanopy) {
                float dx=Math.abs(x)+.5f,dz=Math.abs(z)+.5f;
                if(dx*dx+dz*dz>row*row) continue;
            } else if(acacia) {
                int ax=Math.abs(x),az=Math.abs(z);
                if(y==0?(ax>1||az>1)&&ax!=0&&az!=0:ax==row&&az==row&&row>0) continue;
            } else if(Math.abs(x)==row&&Math.abs(z)==row) {
                if(spruce||pine) { if(row>0) continue; }
                else if(random.nextInt(2)==0||!bush&&y==0) continue;
            }
            var at=anchor.move(x,y,z); int state=world.state(at);
            if(value(state,"persistent","true")||!valid(state)) continue;
            int leafState=leaf.get(world,random,at);
            int wet=FeatureFacts.property(leafState,"waterlogged",world.facts().fluid(state)==1&&world.facts().fluidSource(state)?"true":"false");
            set(world,leaves,at,wet>=0?wet:leafState);
        }
    }

    private boolean leafAt(FeatureRegion w,WorldgenRandom r,Pos p,Set<Pos> leaves) {
        int old=w.state(p);
        if(value(old,"persistent","true")||!valid(old))return false;
        int result=leaf.get(w,r,p);
        int wet=FeatureFacts.property(result,"waterlogged",w.facts().fluid(old)==1&&w.facts().fluidSource(old)?"true":"false");
        set(w,leaves,p,wet>=0?wet:result);
        return true;
    }
    private void specialRow(FeatureRegion w,WorldgenRandom r,Pos p,Set<Pos> leaves,int radius,int y,boolean twice) {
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
    private void specialCrown(FeatureRegion w,WorldgenRandom r,Pos p,Set<Pos> leaves,Crown a,int radius,int offset,int height) {
        int rad=radius+a.extra;boolean twice=a.doubleTrunk;
        switch(leafType) {
            case "minecraft:jungle_foliage_placer" -> {
                int h=(twice?height:1+r.nextInt(2));
                for(int y=offset;y>=offset-h;y--)specialRow(w,r,p,leaves,rad+1-y,y,twice);
            }
            case "minecraft:dark_oak_foliage_placer" -> {
                specialRow(w,r,p,leaves,rad+2,offset-1,twice);
                if(twice) {
                    specialRow(w,r,p,leaves,rad+3,offset,true);
                    specialRow(w,r,p,leaves,rad+2,offset+1,true);
                    if(r.nextBoolean())specialRow(w,r,p,leaves,rad,offset+2,true);
                } else specialRow(w,r,p,leaves,rad+1,offset,false);
            }
            case "minecraft:mega_pine_foliage_placer" -> {
                int prev=0;
                for(int y=-height+offset;y<=offset;y++) {
                    int yo=-y,smooth=rad+(int)Math.floor((float)yo/(float)height*3.5f);
                    int jagged=yo>0&&smooth==prev&&((p.y()+y)&1)==0?smooth+1:smooth;
                    specialRow(w,r,p,leaves,jagged,y,twice);prev=smooth;
                }
            }
            case "minecraft:random_spread_foliage_placer" -> {
                int attempts=num(leafConfig,"leaf_placement_attempts",0,256,0);
                for(int i=0;i<attempts;i++) {
                    int x=below(r,radius)-below(r,radius),y=below(r,height)-below(r,height),z=below(r,radius)-below(r,radius);
                    leafAt(w,r,p.move(x,y,z),leaves);
                }
            }
            case "minecraft:cherry_foliage_placer" -> {
                int n=rad-1;
                specialRow(w,r,p,leaves,n-2,offset+height-3,twice);
                specialRow(w,r,p,leaves,n-1,offset+height-4,twice);
                for(int y=height-5;y>=0;y--)specialRow(w,r,p,leaves,n,offset+y,twice);
                hangingRow(w,r,p,leaves,n,offset-1,twice);
                hangingRow(w,r,p,leaves,n-1,offset-2,twice);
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
                        case "minecraft:fancy_foliage_placer" -> rad+(y!=offset&&y!=offset-height?1:0);
                        default -> rad;
                    };
                    specialRow(w,r,p,leaves,n,y,twice);
                }
            }
        }
    }
    private static int below(WorldgenRandom r,int n){return n<=0?0:r.nextInt(n);}
    private void hangingRow(FeatureRegion w,WorldgenRandom r,Pos p,Set<Pos> leaves,int radius,int y,boolean twice) {
        specialRow(w,r,p,leaves,radius,y,twice);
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
    private boolean extension(FeatureRegion w,WorldgenRandom r,Pos center,Pos p,float chance,Set<Pos> leaves) {
        if(Math.abs(center.x()-p.x())+Math.abs(center.y()-1-p.y())+Math.abs(center.z()-p.z())>=7||r.nextFloat()>chance)return false;
        return leafAt(w,r,p,leaves);
    }
    private static int rhombusCut(int x,int z,int radius,boolean partial,boolean flip) {
        boolean small=flip?(x>0&&z>0||z<0&&x<0):(x>0&&z<0||z>0&&x<0);
        return small?radius-1:partial?radius+1:radius;
    }
    private void poplarRow(FeatureRegion w,WorldgenRandom r,Pos p,Set<Pos> leaves,int radius,int y,boolean twice,int height,boolean flip) {
        boolean partial=y==height-1||y==height-2;
        float hole=TreeDecorators.chance(leafConfig,"side_hole_chance");
        for(int x=-radius;x<=radius+(twice?1:0);x++)for(int z=-radius;z<=radius+(twice?1:0);z++) {
            int ax=Math.abs(x),az=Math.abs(z),cut=rhombusCut(x,z,radius,partial,flip);
            if(partial&&(ax==radius||az==radius))continue;
            int removal=r.nextFloat()<=hole?1:0;
            if(ax+az<=radius*2-cut-removal)leafAt(w,r,p.move(x,y,z),leaves);
        }
    }
    private void poplarLogs(FeatureRegion w,WorldgenRandom r,Pos p,Set<Pos> leaves,int radius,int y,boolean twice,int height,boolean flip) {
        boolean partial=y==height-1||y==height-2;
        for(int x=-radius;x<=radius+(twice?1:0);x++)for(int z=-radius;z<=radius+(twice?1:0);z++) {
            int ax=Math.abs(x),az=Math.abs(z),cut=rhombusCut(x,z,radius,partial,flip);
            if(ax+az>radius*2-cut-2||!(az==0&&radius-ax>=4||ax==0&&radius-az>=4))continue;
            Pos q=p.move(x,y,z);int expected=leaf.get(w,r,q);
            if(w.state(q)==expected) {
                int s=trunk.get(w,r,q),axis=FeatureFacts.property(s,"axis",az==0?"x":"z");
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
    private boolean log(FeatureRegion w,WorldgenRandom r,Pos p,Set<Pos> trunks,String axis) {
        if(!validTrunk(w.state(p)))return false;
        putLog(w,r,p,trunks,axis);return true;
    }
    private List<Crown> otherTrunk(FeatureRegion w,WorldgenRandom r,Pos p,int h,Set<Pos> trunks) {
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
                if(PROPERTIES.air(s)||leavesBlock(w,s))for(int[] off:new int[][]{{0,0},{1,0},{0,1},{1,1}})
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
    private Crown cherryBranch(FeatureRegion w,WorldgenRandom r,Pos p,int h,int start,int d,boolean continues,Set<Pos> logs) {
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
    private static boolean leavesBlock(FeatureRegion w,int s){return w.facts().shape(s).equals("LeavesBlock");}

    private List<Crown> fork(FeatureRegion world,WorldgenRandom random,Pos origin,int height,Set<Pos> trunks) {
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

    private List<Pos> fancy(FeatureRegion world,WorldgenRandom random,Pos p,int clipped,Set<Pos> trunks) {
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

    private boolean limb(FeatureRegion world,WorldgenRandom random,Pos a,Pos end,Set<Pos> trunks,boolean place) {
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

    private void putLog(FeatureRegion world,WorldgenRandom random,Pos at,Set<Pos> positions,String axis) {
        if(!validTrunk(world.state(at))) return;
        int result=trunk.get(world,random,at);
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

    private void finish(FeatureRegion world,Set<Pos> trunks,Set<Pos> leaves,Set<Pos> roots,Set<Pos> decorations) {
        var shape=new HashSet<>(trunks); shape.addAll(roots); shape.addAll(decorations);
        var extent=new HashSet<>(shape); extent.addAll(leaves);
        int minX=extent.stream().mapToInt(Pos::x).min().orElseThrow(),maxX=extent.stream().mapToInt(Pos::x).max().orElseThrow(),
            minY=extent.stream().mapToInt(Pos::y).min().orElseThrow(),maxY=extent.stream().mapToInt(Pos::y).max().orElseThrow(),
            minZ=extent.stream().mapToInt(Pos::z).min().orElseThrow(),maxZ=extent.stream().mapToInt(Pos::z).max().orElseThrow();
        List<Pos> current=new ArrayList<>(trunks);
        for(int distance=1;distance<7&&!current.isEmpty();distance++) {
            var next=new ArrayList<Pos>();
            for(int i=current.size()-1;i>=0;i--) for(var d:NetherDecoration.SIDES) {
                var at=NetherDecoration.moved(current.get(i),d);
                if(at.x()<minX||at.x()>maxX||at.y()<minY||at.y()>maxY||at.z()<minZ||at.z()>maxZ||shape.contains(at)) continue;
                int s=world.state(at),prior=leafDistance(world.facts(),s);
                if(prior==7&&!world.facts().shape(s).equals("LeavesBlock")) continue;
                if(prior>=distance) {
                    int translated=FeatureFacts.property(s,"distance",Integer.toString(distance));
                    if(translated>=0) world.set(at,translated,FLAGS);
                    shape.add(at);
                    if(distance+1<7) next.add(at);
                }
            }
            current=next;
        }
        shape.addAll(leaves);
        for(int x=minX;x<=maxX;x++) for(int y=minY;y<=maxY;y++) line(world,shape,new Pos(x,y,minZ),3,maxZ-minZ+1);
        for(int z=minZ;z<=maxZ;z++) for(int x=minX;x<=maxX;x++) line(world,shape,new Pos(x,minY,z),1,maxY-minY+1);
        for(int y=minY;y<=maxY;y++) for(int z=minZ;z<=maxZ;z++) line(world,shape,new Pos(minX,y,z),5,maxX-minX+1);
    }

    private void line(FeatureRegion world,Set<Pos> shape,Pos first,int positive,int length) {
        boolean previous=false;
        var at=first; int[] step=NetherDecoration.SIDES[positive];
        for(int i=0;i<=length;i++,at=NetherDecoration.moved(at,step)) {
            boolean full=i<length&&shape.contains(at);
            if(!previous&&full) face(world,at,positive^1);
            if(previous&&!full) face(world,NetherDecoration.moved(at,NetherDecoration.SIDES[positive^1]),positive);
            previous=full;
        }
    }

    private void face(FeatureRegion world,Pos at,int direction) {
        var neighbor=NetherDecoration.moved(at,NetherDecoration.SIDES[direction]);
        int before=world.state(at),other=world.state(neighbor);
        int adjusted=update(world,at,before,direction,other);
        if(adjusted!=before) world.set(at,adjusted,2);
        int next=update(world,neighbor,other,direction^1,adjusted);
        if(next!=other) world.set(neighbor,next,2);
    }

    private int update(FeatureRegion world,Pos p,int state,int direction,int neighbor) {
        var facts=world.facts();
        String shape=facts.shape(state);
        return switch(shape) {
            case "BlockBehaviour" -> state;
            case "BeehiveBlock" -> {
                if(FeatureFacts.block(neighbor).equals("minecraft:fire")&&world.blockEntity(p,"minecraft:bee_nest"))
                    throw new UnsupportedOperationException("fire against an occupied worldgen hive is not yet ported");
                yield state;
            }
            case "LeavesBlock" -> {
                if(value(state,"waterlogged","true")) world.schedule(true,1,p,0);
                if(leafDistance(facts,state)!=leafDistance(facts,neighbor)+1)
                    world.schedule(false,FeatureFacts.blockId(state),p,0);
                yield state;
            }
            case "SnowyBlock" -> direction==1
                    ?FeatureFacts.property(state,"snowy",snow.contains(FeatureFacts.block(neighbor))?"true":"false"):state;
            case "VegetationBlock","SnowLayerBlock","CarpetBlock" -> predicates.survives(world,p,state)?state:FeatureRegion.AIR;
            case "VineBlock" -> direction==0?state:FeatureWallAttachments.vine(world,p,state);
            case "MossyCarpetBlock" -> {
                if(!predicates.survives(world,p,state)) yield FeatureRegion.AIR;
                int updated=MossCarpetPlacement.update(world,p,state,false);
                yield MossCarpetPlacement.hasFaces(updated)?updated:FeatureRegion.AIR;
            }
            case "MultifaceBlock" -> {
                tickWater(world,p,state);
                yield FeatureWallAttachments.multiface(facts,state,direction,neighbor);
            }
            case "DoublePlantBlock","PitcherCropBlock","SmallDripleafBlock" -> {
                if(facts.shape(state).equals("SmallDripleafBlock")) tickWater(world,p,state);
                boolean paired=!facts.shape(state).equals("PitcherCropBlock")||value(state,"age","3")||value(state,"age","4");
                boolean lower=!value(state,"half","upper");
                if(paired&&direction<2&&lower==(direction==1)
                        &&(!sameBlock(state,neighbor)||value(neighbor,"half","upper")!=lower))
                    yield FeatureRegion.AIR;
                yield predicates.survives(world,p,state)?state:FeatureRegion.AIR;
            }
            case "ShelfMushroomBlock" -> value(state,"facing",FACE[direction^1])&&!predicates.survives(world,p,state)?FeatureRegion.AIR:state;
            case "HugeMushroomBlock" -> sameBlock(state,neighbor)?FeatureFacts.property(state,FACE[direction],"false"):state;
            case "CocoaBlock" -> value(state,"facing",FACE[direction])&&!predicates.survives(world,p,state)?FeatureRegion.AIR:state;
            case "BaseTorchBlock" -> direction==0&&!predicates.survives(world,p,state)?FeatureRegion.AIR:state;
            case "MangrovePropaguleBlock" -> {
                tickWater(world,p,state);
                yield predicates.survives(world,p,state)?state:FeatureRegion.AIR;
            }
            case "SeagrassBlock" -> {
                if(!predicates.survives(world,p,state)) yield FeatureRegion.AIR;
                world.schedule(true,1,p,0);
                yield state;
            }
            case "CactusBlock","FrogspawnBlock","SeaPickleBlock","BubbleColumnBlock","ChorusFlowerBlock","ChorusPlantBlock",
                    "GrowingPlantHeadBlock","GrowingPlantBodyBlock","AttachedStemBlock","FarmlandBlock","CreakingHeartBlock" ->
                    PlantNeighborTopology.update(shape,predicates,world,p,state,direction,neighbor);
            case "HangingRootsBlock","SporeBlossomBlock" -> {
                if(direction==1&&!predicates.survives(world,p,state)) yield FeatureRegion.AIR;
                if(facts.shape(state).equals("HangingRootsBlock")) tickWater(world,p,state);
                yield state;
            }
            case "BigDripleafBlock" -> {
                if(direction==0&&!predicates.survives(world,p,state)) yield FeatureRegion.AIR;
                tickWater(world,p,state);
                yield direction==1&&sameBlock(state,neighbor)
                        ?FeatureFacts.copyProperties(SurfaceAssets.state("minecraft:big_dripleaf_stem"),state):state;
            }
            case "BigDripleafStemBlock" -> {
                if(direction<2&&!predicates.survives(world,p,state))
                    world.schedule(false,FeatureFacts.blockId(state),p,0);
                tickWater(world,p,state);
                yield state;
            }
            case "BambooSaplingBlock" -> {
                if(!predicates.survives(world,p,state)) yield FeatureRegion.AIR;
                yield direction==1&&FeatureFacts.block(neighbor).equals("minecraft:bamboo")
                        ?SurfaceAssets.state("minecraft:bamboo"):state;
            }
            case "AmethystClusterBlock","AbstractCrystalClusterBlock","BaseCoralWallFanBlock" -> {
                tickWater(world,p,state);
                yield value(state,"facing",FACE[direction^1])&&!predicates.survives(world,p,state)?FeatureRegion.AIR:state;
            }
            case "BaseCoralPlantTypeBlock" -> {
                tickWater(world,p,state);
                yield direction==0&&!predicates.survives(world,p,state)?FeatureRegion.AIR:state;
            }
            case "HangingMossBlock" -> {
                if(!predicates.survives(world,p,state)) world.schedule(false,FeatureFacts.blockId(state),p,0);
                yield FeatureFacts.property(state,"tip",Boolean.toString(!sameBlock(state,world.state(p.move(0,-1,0)))));
            }
            case "FallingBlock","BrushableBlock" -> {
                world.schedule(false,FeatureFacts.blockId(state),p,0);
                yield state;
            }
            case "PathBlock","SugarCaneBlock","BambooStalkBlock" -> {
                if((!shape.equals("PathBlock")||direction==1)&&!predicates.survives(world,p,state))
                    world.schedule(false,FeatureFacts.blockId(state),p,0);
                if(shape.equals("BambooStalkBlock")&&direction==1&&sameBlock(state,neighbor)
                        &&value(state,"age","0")&&value(neighbor,"age","1"))
                    yield FeatureFacts.property(state,"age","1");
                yield state;
            }
            case "MangroveRootsBlock","SlabBlock","ChainBlock","TrapDoorBlock","BaseRailBlock","EnderChestBlock",
                    "BarrierBlock","CandleBlock","ConduitBlock","CopperGolemStatueBlock","DecoratedPotBlock",
                    "DriedGhastBlock","HeavyCoreBlock","LightBlock","LightningRodBlock","SculkSensorBlock",
                    "SculkShriekerBlock","ShelfBlock","SignBlock","WaterloggedTransparentBlock" -> {
                tickWater(world,p,state);
                yield state;
            }
            case "CampfireBlock" -> {
                tickWater(world,p,state);
                yield direction==0?FeatureFacts.property(state,"signal_fire",Boolean.toString(FeatureFacts.block(neighbor).equals("minecraft:hay_block"))):state;
            }
            case "LiquidBlock" -> {
                if(facts.fluidSource(state)||facts.fluidSource(neighbor)) world.schedule(true,facts.fluid(state),p,0);
                if(direction==0&&facts.fluid(state)==1&&facts.fluidSource(state)&&facts.fluidAmount(state)==8) {
                    String support=FeatureFacts.block(neighbor);
                    if(facts.resolve("block","#minecraft:enables_bubble_column_drag_down").contains(support)||
                            facts.resolve("block","#minecraft:enables_bubble_column_push_up").contains(support))
                        world.schedule(false,FeatureFacts.blockId(state),p,0);
                }
                yield state;
            }
            default -> throw new UnsupportedOperationException("tree neighbor shape not yet ported: "+facts.shape(state));
        };
    }

    private static boolean sameBlock(int state,int other) {
        return FeatureFacts.blockId(state)==FeatureFacts.blockId(other);
    }
    private static void tickWater(FeatureRegion world,Pos p,int state) {
        if(value(state,"waterlogged","true")) world.schedule(true,1,p,0);
    }

    private int leafDistance(FeatureFacts facts,int state) {
        if(keepsLeaves.contains(FeatureFacts.block(state))) return 0;
        if(facts.shape(state).equals("LeavesBlock")) for(int d=1;d<7;d++) if(value(state,"distance",Integer.toString(d))) return d;
        return 7;
    }
    private boolean valid(int state) { return PROPERTIES.air(state)||replaces.contains(FeatureFacts.block(state)); }
    private boolean validTrunk(int state) { return valid(state)||trunkThrough.contains(FeatureFacts.block(state)); }
    private static boolean value(int state,String name,String value) { return FeatureFacts.property(state,name,value)==state; }

    private static void set(FeatureRegion world,java.util.Collection<Pos> positions,Pos at,int state) {
        if(state>=0) { positions.add(at); world.set(at,state,FLAGS); }
    }

    private static int num(Map<?,?> raw,String key,int min,int max,int fallback) {
        if(!raw.containsKey(key)) return fallback;
        int n=SurfaceAssets.i(raw.get(key));
        if(n<min||n>max) throw new IllegalArgumentException(key+" outside tree codec range");
        return n;
    }
    private static String kind(Map<?,?> raw) { return ClimateRouter.qualified(SurfaceAssets.text(raw.get("type"))); }
}
