package calcite.world;

// Port of pinned MIT Calcite worldgen/jigsaw.calx structure start assembly.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static calcite.world.JigsawPools.*;
import static calcite.world.StructureStarts.Box;
import static calcite.world.StructureStarts.Piece;

/** Ordered, detached jigsaw assembly; no feature blocks, processors or entities are placed. */
final class JigsawPlacement {
    private static final Point ORIGIN=new Point(0,0,0);
    private static final List<Integer> TURNS=List.of(0,1,2,3);
    private static final List<String> ROTATIONS=List.of("NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90");
    private static final int MAX_PIECES=4096;
    private static final boolean NATIVE_SINGLE_ORDER=Boolean.getBoolean("calcite.referenceNativeJigsawSingleOrder");

    interface Context {
        int bottom();
        int top();
        int surfaceHeight(int x,int z);
        boolean validBiome(int x,int y,int z);
        default boolean anyBiomeInColumn(int x,int z) {
            for (int q=bottom()>>2;q<=top()>>2;q++) if (validBiome(x,q<<2,z)) return true;
            return false;
        }
    }
    record Config(String startPool,String startConnector,CarverProviders.Height height,Object aliases,boolean project,int maxDepth,
                  int horizontal,int vertical,boolean expansion,boolean hasPadding,int padBottom,int padTop,boolean ignoreWaterlogging) {
        static Config read(Map<?,?> row) {
            if (!"minecraft:jigsaw".equals(row.get("type"))) throw new IllegalArgumentException("not a jigsaw structure");
            var height=CarverProviders.height(row.get("start_height"));
            Object project=row.get("project_start_to_heightmap");
            if (project!=null && !project.equals("WORLD_SURFACE_WG")) throw new IllegalArgumentException("unported jigsaw heightmap");
            int size=SurfaceAssets.i(row.get("size"));
            Object range=row.get("max_distance_from_center");
            int horizontal,vertical;
            if (range instanceof Map<?,?> distances) {
                horizontal=SurfaceAssets.i(distances.get("horizontal"));
                vertical=distances.containsKey("vertical") ? SurfaceAssets.i(distances.get("vertical")) : 4064;
            } else horizontal=vertical=SurfaceAssets.i(range);
            if (horizontal<1 || horizontal>128 || vertical<1 || vertical>4064 || size<0 || size>20)
                throw new IllegalArgumentException("jigsaw size bounds");
            Object padding=row.get("dimension_padding");
            int low=0, high=0;
            if (padding instanceof Number) low=high=SurfaceAssets.i(padding);
            else if (padding instanceof Map<?,?> bounds) {
                low=bounds.containsKey("bottom")?Math.max(0,SurfaceAssets.i(bounds.get("bottom"))):0;
                high=bounds.containsKey("top")?Math.max(0,SurfaceAssets.i(bounds.get("top"))):0;
            }
            if (low<0 || high<0) throw new IllegalArgumentException("invalid jigsaw padding");
            String liquid=row.containsKey("liquid_settings") ? SurfaceAssets.text(row.get("liquid_settings")) : "apply_waterlogging";
            if (!Set.of("apply_waterlogging","ignore_waterlogging").contains(liquid))
                throw new IllegalArgumentException("invalid jigsaw liquid setting");
            return new Config(ClimateRouter.qualified(SurfaceAssets.text(row.get("start_pool"))),
                    row.containsKey("start_jigsaw_name") ? ClimateRouter.qualified(SurfaceAssets.text(row.get("start_jigsaw_name"))) : null,
                    height,row.get("pool_aliases"),project!=null,size,horizontal,vertical,SurfaceAssets.bool(row.get("use_expansion_hack")),
                    padding!=null,low,high,liquid.equals("ignore_waterlogging"));
        }
    }

    static final class Available {
        final Box bounds;
        private final ArrayList<Box> taken=new ArrayList<>();
        private Map<Long,List<Box>> cells;

        Available(Box bounds) { this.bounds=bounds; }
        void add(Box piece) {
            taken.add(piece);
            if(cells!=null)index(piece);
            else if(taken.size()==16) {
                cells=new HashMap<>();
                for(var prior:taken)index(prior);
            }
        }
        private void index(Box piece) {
            for(int x=piece.minX()>>4;x<=(piece.maxX()>>4);x++)
                for(int z=piece.minZ()>>4;z<=(piece.maxZ()>>4);z++)
                    cells.computeIfAbsent(cell(x,z),k->new ArrayList<>()).add(piece);
        }
        private static long cell(int x,int z) { return ((long)x<<32)|(z&0xffffffffL); }
        boolean fits(Box inside) {
            if (!inside(bounds,new Point(inside.minX(),inside.minY(),inside.minZ())) ||
                    !inside(bounds,new Point(inside.maxX(),inside.maxY(),inside.maxZ()))) return false;
            if(cells!=null&&inside.minX()<=inside.maxX()&&inside.minZ()<=inside.maxZ()) {
                int x0=inside.minX()>>4,x1=inside.maxX()>>4,z0=inside.minZ()>>4,z1=inside.maxZ()>>4;
                if((long)(x1-x0+1)*(z1-z0+1)<taken.size()) {
                    for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++) {
                        var bucket=cells.get(cell(x,z));
                        if(bucket!=null)for(var prior:bucket)if(overlap(prior,inside))return false;
                    }
                    return true;
                }
            }
            for (Box box:taken) if (overlap(box,inside)) return false;
            return true;
        }
    }
    private record Junction(Point other,int ground,int delta,boolean rigid) {
        Tag tag() {
            var fields=new HashMap<String,Tag>();
            fields.put("source_x",new IntTag(other.x()));
            fields.put("source_ground_y",new IntTag(ground));
            fields.put("source_z",new IntTag(other.z()));
            fields.put("delta_y",new IntTag(delta));
            fields.put("dest_proj",new StringTag(rigid?"rigid":"terrain_matching"));
            return new CompoundTag(fields);
        }
    }
    private record Placed(Element element,Point p,int rotation,int ground,Box box,List<Junction> junctions) {
        Placed(Element element,Point p,int rotation,int ground,Box box) {
            this(element,p,rotation,ground,box,new ArrayList<>());
        }
        Piece piece(boolean ignore) {
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("PosX",new IntTag(p.x()));
            fields.put("PosY",new IntTag(p.y()));
            fields.put("PosZ",new IntTag(p.z()));
            fields.put("ground_level_delta",new IntTag(ground));
            fields.put("pool_element",element.save());
            fields.put("rotation",new StringTag(ROTATIONS.get(rotation)));
            fields.put("junctions",new ListTag(junctions.isEmpty()?0:10,junctions.stream().map(Junction::tag).toList()));
            if (ignore) fields.put("liquid_settings",new StringTag("ignore_waterlogging"));
            return new Piece("minecraft:jigsaw",box,-1,0,fields);
        }
    }
    private record Waiting(Placed piece,Available context,int depth,int priority) {}

    private final JigsawPools assets;
    private final Context world;
    private final Config config;
    private final WorldgenRandom random;
    private final List<Placed> placed=new ArrayList<>();
    private final List<Waiting> waiting=new ArrayList<>();
    private final Map<String,Integer> poolMax=new HashMap<>();
    private final boolean nativeSingleOrder;
    private Map<String,String> aliases=Map.of();

    private JigsawPlacement(JigsawPools assets,Context world,Config config,WorldgenRandom random) {
        this.assets=assets;
        this.world=world;
        this.config=config;
        this.random=random;
        nativeSingleOrder=NATIVE_SINGLE_ORDER&&assets.completeStock();
    }
    static List<Piece> generate(JigsawPools assets,Context world,Config config,int x,int z,long seed,
                                CarverProviders.Bounds generator,WorldgenRandom rng) {
        int height=config.height.draw(rng,generator);
        return new JigsawPlacement(assets,world,config,rng).generate(new Point(x,height,z),seed,false);
    }

    /** Native probing stops after validating and placing the first piece. */
    static List<Piece> probe(JigsawPools assets,Context world,Config config,int x,int z,long seed,
                             CarverProviders.Bounds generator,WorldgenRandom rng){
        int height=config.height.draw(rng,generator);
        return new JigsawPlacement(assets,world,config,rng).generate(new Point(x,height,z),seed,true);
    }

    private List<Piece> generate(Point position,long seed,boolean probe) {
        aliases=JigsawAliases.at(config.aliases,seed,position);
        int rotation=random.nextInt(4);
        Pool pool=assets.pool(config.startPool);
        Pool other=assets.optionalPool(alias(config.startPool));
        if (other!=null) pool=other;
        if (pool.weighted().isEmpty()) return List.of();
        Element initial=pool.weighted().get(random.nextInt(pool.weighted().size()));
        if (initial.kind()==Kind.EMPTY) return List.of();
        Point anchor=position;
        if (config.startConnector!=null) {
            var found=assets.at(initial,position,rotation,random).stream()
                    .filter(c -> config.startConnector.equals(c.name())).findFirst();
            if (found.isEmpty()) return List.of();
            anchor=found.get().pos();
        }
        var local=anchor.minus(position);
        Point origin=position.minus(local);
        Box original=assets.bounds(initial,origin,rotation);
        int centerX=(original.minX()+original.maxX())/2;
        int centerZ=(original.minZ()+original.maxZ())/2;
        int bottom=origin.y();
        if (config.project) {
            if (!world.anyBiomeInColumn(centerX,centerZ)) return List.of();
            bottom=position.y()+world.surfaceHeight(centerX,centerZ);
        }
        int dy=bottom-(original.minY()+1);
        Box box=move(original,dy);
        if (config.hasPadding && (box.minY()<world.bottom()+config.padBottom || box.maxY()>world.top()-config.padTop))
            return List.of();
        int centerY=bottom+local.y();
        if (!world.validBiome(centerX,centerY,centerZ) || config.maxDepth<=0) return List.of();
        var center=new Placed(initial,origin.plus(new Point(0,dy,0)),rotation,1,box);
        placed.add(center);
        if(probe)return List.of(center.piece(config.ignoreWaterlogging));
        var open=new Available(new Box(centerX-config.horizontal,Math.max(centerY-config.vertical,world.bottom()+config.padBottom),
                centerZ-config.horizontal,centerX+config.horizontal,
                Math.min(centerY+config.vertical,world.top()-config.padTop),centerZ+config.horizontal));
        open.add(box);
        children(new Waiting(center,open,0,0));
        while (!waiting.isEmpty()) {
            int best=0;
            for (int i=1;i<waiting.size();i++) if (waiting.get(i).priority>waiting.get(best).priority) best=i;
            children(waiting.remove(best));
        }
        return placed.stream().map(p -> p.piece(config.ignoreWaterlogging)).toList();
    }

    private void children(Waiting task) {
        Placed source=task.piece;
        Available local=null;
        for (Connector connector:assets.at(source.element,source.p,source.rotation,random)) {
            Point adjacent=connector.pos().plus(connector.front().step);
            int sourceY=source.box.minY(), relativeY=connector.pos().y()-sourceY;
            Pool targets=assets.optionalPool(alias(connector.pool()));
            if (targets==null) continue;  // The reference warns and skips an absent connector pool.
            Pool fallback=assets.pool(targets.fallback());
            if (targets.weighted().isEmpty() && !targets.id().equals(EMPTY)
                    || fallback.weighted().isEmpty() && !fallback.id().equals(EMPTY)) continue;
            Available free=task.context;
            if (inside(source.box,adjacent)) {
                if (local==null) local=new Available(source.box);
                free=local;
            }
            var elements=new ArrayList<Element>();
            if (task.depth!=config.maxDepth) elements.addAll(shuffled(targets.weighted(),random));
            elements.addAll(shuffled(fallback.weighted(),random));
            Integer surface=null;
            target:
            for (Element element:elements) {
                if (element.kind()==Kind.EMPTY) break;
                SingleOrder single=nativeSingleOrder&&(element.kind()==Kind.SINGLE||element.kind()==Kind.LEGACY)?new SingleOrder():null;
                int expandCached=-1;
                for (int rot:shuffled(TURNS,random)) {
                    List<Connector> joints;
                    if(single!=null){
                        assets.singleOrder(element,ORIGIN,random,single);joints=null;
                    }else joints=assets.at(element,ORIGIN,rot,random);
                    Box unshifted=assets.bounds(element,ORIGIN,rot);
                    int span;
                    if(single!=null){
                        // Native expansion examines the identical raw
                        // interior links at rotation zero, once per
                        // target element. Shuffle order is still
                        // regenerated for EVERY attempted turn.
                        if(expandCached<0)expandCached=expansionRaw(rot==0?unshifted:assets.bounds(element,ORIGIN,0),single);
                        span=expandCached;
                    }else span=expansion(unshifted,joints);
                    int candidates=single==null?joints.size():single.size();
                    for(int index=0;index<candidates;index++){
                        Connector joint=single==null?joints.get(index):single.get(index);
                        if(single==null?!connector.attaches(joint):!connector.attachesTurned(joint,rot)) continue;
                        // The raw target position is rotated only
                        // after can_attach_turned succeeds.
                        Point localJoint=single==null?joint.pos():joint.pos().rotate(rot);
                        Point origin=adjacent.minus(localJoint);
                        Box raw=assets.bounds(element,origin,rot);
                        int targetYLocal=localJoint.y();
                        int delta=relativeY-targetYLocal+connector.front().step.y();
                        int newY;
                        if (source.element.rigid() && element.rigid()) newY=sourceY+delta;
                        else {
                            if (surface==null) surface=world.surfaceHeight(connector.pos().x(),connector.pos().z());
                            newY=surface-targetYLocal;
                        }
                        int offset=newY-raw.minY();
                        var box=move(raw,offset);
                        if (span>0) box=new Box(box.minX(),box.minY(),box.minZ(),box.maxX(),
                                Math.max(box.maxY(),box.minY()+Math.max(span+1,box.maxY()-box.minY())),box.maxZ());
                        if (!free.fits(box)) continue;
                        if (placed.size()==MAX_PIECES) throw new IllegalArgumentException("bounded jigsaw piece count exceeded");
                        free.add(box);
                        int ground=element.rigid()?source.ground-delta:1;
                        int junction=source.element.rigid() ? sourceY+relativeY
                                : element.rigid() ? newY+targetYLocal : surface+delta/2;
                        source.junctions.add(new Junction(adjacent,junction-relativeY+source.ground,delta,element.rigid()));
                        var child=new Placed(element,origin.plus(new Point(0,offset,0)),rot,ground,box);
                        child.junctions.add(new Junction(connector.pos(),junction-targetYLocal+ground,-delta,source.element.rigid()));
                        placed.add(child);
                        if (task.depth+1<=config.maxDepth) waiting.add(new Waiting(child,free,task.depth+1,connector.placement()));
                        break target;
                    }
                }
            }
        }
    }

    private int expansion(Box prospective,List<Connector> joints) {
        if (!config.expansion || prospective.maxY()-prospective.minY()+1>16) return 0;
        int span=0;
        for (Connector joint:joints) {
            if (!inside(prospective,joint.pos().plus(joint.front().step))) continue;
            Pool pool=assets.optionalPool(alias(joint.pool()));
            if (pool==null) continue;
            span=Math.max(span,maxSize(pool));
            Pool fallback=assets.optionalPool(pool.fallback());
            if (fallback!=null) span=Math.max(span,maxSize(fallback));
        }
        return span;
    }
    private int expansionRaw(Box prospective,SingleOrder joints){
        if(!config.expansion||prospective.maxY()-prospective.minY()+1>16)return 0;
        int span=0;
        for(int i=0;i<joints.size();i++){
            Connector joint=joints.get(i);
            if(!inside(prospective,joint.pos().plus(joint.front().step)))continue;
            Pool pool=assets.optionalPool(alias(joint.pool()));
            if(pool==null)continue;
            span=Math.max(span,maxSize(pool));
            Pool fallback=assets.optionalPool(pool.fallback());
            if(fallback!=null)span=Math.max(span,maxSize(fallback));
        }
        return span;
    }
    private int maxSize(Pool pool) {
        return poolMax.computeIfAbsent(pool.id(),id -> {
            int result=0;
            for (Element child:pool.weighted()) {
                if (child.kind()==Kind.EMPTY) continue;
                Box box=assets.bounds(child,ORIGIN,0);
                result=Math.max(result,box.maxY()-box.minY()+1);
            }
            return result;
        });
    }
    private String alias(String id) { return aliases.getOrDefault(id,id); }
    private static Box move(Box b,int y) { return new Box(b.minX(),b.minY()+y,b.minZ(),b.maxX(),b.maxY()+y,b.maxZ()); }
    private static boolean inside(Box b,Point p) {
        return p.x()>=b.minX() && p.x()<=b.maxX() && p.y()>=b.minY() && p.y()<=b.maxY() && p.z()>=b.minZ() && p.z()<=b.maxZ();
    }
    private static boolean overlap(Box a,Box b) {
        return a.maxX()>=b.minX() && a.minX()<=b.maxX() && a.maxY()>=b.minY() && a.minY()<=b.maxY()
                && a.maxZ()>=b.minZ() && a.minZ()<=b.maxZ();
    }
}
