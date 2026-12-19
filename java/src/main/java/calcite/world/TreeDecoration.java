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
    private static final ChunkProperties PROPERTIES=ChunkProperties.vanilla26_4_1();
    private final FeatureProviders.Provider trunk,soil,leaf;
    private final FeaturePredicates predicates;
    private final Set<String> replaces,logs,keepsLeaves,snow;
    private final int base,randA,randB,height,limit,upperLimit,lower,upper,middle,clipped;
    private final boolean bush,fancyCanopy,fancyTrunk,forking,acacia,spruce,pine,ignoreVines,three;
    private final CarverProviders.IntDraw radius,offset,canopyHeight;
    private final List<Map<?,?>> decorators;
    private final FeatureProviders providers;
    private final FeatureFacts facts;

    TreeDecoration(Map<?,?> raw,FeatureProviders providers,FeaturePredicates predicates,FeatureFacts facts) {
        this.predicates=predicates;this.providers=providers;this.facts=facts;
        var tr=SurfaceAssets.map(raw.get("trunk_placer"));
        var fo=SurfaceAssets.map(raw.get("foliage_placer"));
        var size=SurfaceAssets.map(raw.get("minimum_size"));
        String trunkType=kind(tr),leafType=kind(fo),sizeType=kind(size);
        if(!Set.of("minecraft:straight_trunk_placer","minecraft:fancy_trunk_placer","minecraft:forking_trunk_placer").contains(trunkType)||raw.containsKey("root_placer"))
            throw new UnsupportedOperationException("tree trunk or root placer not yet ported: "+trunkType);
        if(!Set.of("minecraft:blob_foliage_placer","minecraft:bush_foliage_placer","minecraft:fancy_foliage_placer",
                "minecraft:spruce_foliage_placer","minecraft:pine_foliage_placer","minecraft:acacia_foliage_placer").contains(leafType))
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
        height=spruce||pine?0:num(fo,"height",0,16,0);
        canopyHeight=spruce?CarverProviders.integer(fo.get("trunk_height"),0,24).sample():
                pine?CarverProviders.integer(fo.get("height"),0,24).sample():null;
        radius=CarverProviders.integer(fo.get("radius"),0,16).sample();
        offset=CarverProviders.integer(fo.get("offset"),0,16).sample();
        limit=num(size,"limit",0,three?80:81,1); upperLimit=num(size,"upper_limit",0,80,1);
        lower=num(size,"lower_size",0,16,0); upper=num(size,"upper_size",0,16,1); middle=num(size,"middle_size",0,16,1);
        clipped=num(size,"min_clipped_height",0,80,81);
        ignoreVines=Boolean.TRUE.equals(raw.get("ignore_vines"));
        replaces=Set.copyOf(facts.resolve("block","#minecraft:replaceable_by_trees"));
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
        int crown=spruce?Math.max(4,wanted-canopyHeight.draw(random)):pine?canopyHeight.draw(random):height;
        int spread=radius.draw(random)+(pine?random.nextInt(Math.max(1,wanted-crown+1)):0);
        if(p.y()<world.level().minY()+1||p.y()+wanted+1>world.level().topExclusive()) return false;
        int fit=free(world,p,wanted);
        if(fit<wanted&&fit<clipped) return false;
        var trunks=new ArrayList<Pos>(); var leaves=new HashSet<Pos>(); var decorations=new HashSet<Pos>();
        var ground=p.move(0,-1,0);
        set(world,trunks,ground,soil.get(world,random,ground));
        List<Crown> attachments;
        if(fancyTrunk) attachments=fancy(world,random,p,fit,trunks).stream().map(a->new Crown(a,0)).toList();
        else if(forking) attachments=fork(world,random,p,fit,trunks);
        else {
            for(int y=0;y<fit;y++) putLog(world,random,p.move(0,y,0),trunks,null);
            attachments=List.of(new Crown(p.move(0,fit,0),0));
        }
        for(var attachment:attachments) {
            var anchor=attachment.anchor;
            int dy=offset.draw(random),spreadWithAttachment=spread+attachment.extra;
            if(acacia) {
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
        trunks.sort(Comparator.comparingInt(Pos::y));
        for(var decorator:decorators) {
            if(kind(decorator).equals("minecraft:beehive"))
                beehive(world,random,TreeDecorators.chance(decorator,"probability"),trunks,leaves,decorations);
            else TreeDecorators.place(decorator,providers,facts,world,random,trunks,leaves,decorations);
        }
        finish(world,trunks,leaves,decorations);
        return true;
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

    private record Crown(Pos anchor,int extra) {}
    private record Attachment(Pos foliage,int base) {}
    private static final int[] HORIZONTAL={2,5,3,4};

    private List<Crown> fork(FeatureRegion world,WorldgenRandom random,Pos origin,int height,List<Pos> trunks) {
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

    private List<Pos> fancy(FeatureRegion world,WorldgenRandom random,Pos p,int clipped,List<Pos> trunks) {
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

    private boolean limb(FeatureRegion world,WorldgenRandom random,Pos a,Pos end,List<Pos> trunks,boolean place) {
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

    private void putLog(FeatureRegion world,WorldgenRandom random,Pos at,List<Pos> positions,String axis) {
        if(!valid(world.state(at))) return;
        int result=trunk.get(world,random,at);
        int change=axis==null?-1:FeatureFacts.property(result,"axis",axis);
        if(!positions.contains(at)) set(world,positions,at,change<0?result:change);
        else world.set(at,change<0?result:change,FLAGS);
    }

    private int free(FeatureRegion world,Pos p,int height) {
        for(int y=0;y<=height+1;y++) {
            int width=y<limit?lower:!three||y>=height-upperLimit?upper:middle;
            for(int x=-width;x<=width;x++) for(int z=-width;z<=width;z++) {
                int state=world.state(p.move(x,y,z)); String block=FeatureFacts.block(state);
                if((!valid(state)&&!logs.contains(block))||(!ignoreVines&&block.equals("minecraft:vine"))) return y-2;
            }
        }
        return height;
    }

    private static void beehive(FeatureRegion world,WorldgenRandom random,float chance,List<Pos> trunks,Set<Pos> leaves,Set<Pos> decorated) {
        if(trunks.isEmpty()||random.nextFloat()>=chance) return;
        int base=trunks.getFirst().y(),height=leaves.isEmpty()
            ?Math.min(base+1+random.nextInt(3),trunks.getLast().y())
            :Math.max(leaves.stream().mapToInt(Pos::y).min().orElseThrow()-1,base+1);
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

    private void finish(FeatureRegion world,List<Pos> roots,Set<Pos> leaves,Set<Pos> decorations) {
        var shape=new HashSet<>(roots); shape.addAll(decorations);
        var extent=new HashSet<>(shape); extent.addAll(leaves);
        int minX=extent.stream().mapToInt(Pos::x).min().orElseThrow(),maxX=extent.stream().mapToInt(Pos::x).max().orElseThrow(),
            minY=extent.stream().mapToInt(Pos::y).min().orElseThrow(),maxY=extent.stream().mapToInt(Pos::y).max().orElseThrow(),
            minZ=extent.stream().mapToInt(Pos::z).min().orElseThrow(),maxZ=extent.stream().mapToInt(Pos::z).max().orElseThrow();
        List<Pos> current=roots;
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
        return switch(facts.shape(state)) {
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

    private int leafDistance(FeatureFacts facts,int state) {
        if(keepsLeaves.contains(FeatureFacts.block(state))) return 0;
        if(facts.shape(state).equals("LeavesBlock")) for(int d=1;d<7;d++) if(value(state,"distance",Integer.toString(d))) return d;
        return 7;
    }
    private boolean valid(int state) { return PROPERTIES.air(state)||replaces.contains(FeatureFacts.block(state)); }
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
