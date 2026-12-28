package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.PlayMapPackets;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.SharedPlayPackets;
import calcite.wire.StockItemOrnaments;
import calcite.wire.StockItemOrnaments.MapMarks;
import calcite.world.StockItemData;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * A bounded stock subset of MapItemSavedData holding. A locked raster stays
 * fixed; unlocked maps require the actual no-draw proof or the narrow
 * owner-bound stock FULL raster transaction.
 * State is shared by the actual world owner, not by world coordinates or
 * unrelated connection IDs; one Carrier represents one live player life.
 */
final class StockLockedMapDelivery {
    private static final int FILLED_MAP=StockItemData.id("minecraft:filled_map");
    private static final int LAST_MAP=StockItemData.id("minecraft:warm_ocean_ruins_map");
    // Pinned stock IDs are contiguous; still verify the exact source item
    // name for every admitted ID, never a generic *_map suffix.
    private static boolean mapItem(int item){
        return item>=FILLED_MAP&&item<=LAST_MAP&&calcite.wire.ScalarItemStacks.stockFilledMap(StockItemData.name(item));
    }
    private static final Equipment[] TICK={Equipment.OFFHAND,Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD,Equipment.BODY,Equipment.SADDLE};
    private static final Equipment[] SEND={Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD,Equipment.OFFHAND,Equipment.BODY,Equipment.SADDLE};
    private record MapStack(int item,int id,boolean unsupportedNamed,boolean hand,StockItemOrnaments.Mark target){}
    private final Thread owner=Thread.currentThread();
    private final StockMapScaling maps;
    private final Map<Integer,MapState> state=new HashMap<>();
    // A native LOCK copies the live saved decoration order while
    // its packed banner index iterates hash buckets and the packed
    // frame index is empty. This projection lasts only for this map
    // owner's actual lifetime.
    private record SavedDecorationLock(StockMapScaling.MapData data,List<StockSavedMapDecorations.Mark> initial,boolean frames){}
    private final Map<Integer,SavedDecorationLock> savedDecorationLocks=new HashMap<>();
    // Registered ordinary live player lives, in the existing admission order.
    // A fixed frame's native recipient is every in-play peer of its level,
    // not everyone who holds the map or every peer on the server.
    private final ArrayList<Carrier> carriers=new ArrayList<>();
    // Observe actual player admissions before their first ordinary map
    // tick. These leases never join the recipient/carrier list.
    private final ArrayList<FrameDrawGuard> frameDrawGuards=new ArrayList<>();
    private final Set<Integer> refused=new HashSet<>(),unreadable=new HashSet<>();
    private final Set<Integer> observedPhysicalFrameMaps=new HashSet<>();
    // Cartography's observation remains monotonic. Drawing coexistence
    // additionally needs each observed row resolved by its actual
    // physical managed view, never by a convenient other frame.
    private final Set<Integer> managedFrameHistory=new HashSet<>(),unmanagedFrameMaps=new HashSet<>();
    private final Map<Integer,Integer> pendingFrameObservations=new HashMap<>();
    private boolean unknownFrameObservation;
    private long frameValidations;
    long frameValidationCount(){check();return frameValidations;}

    StockLockedMapDelivery(StockMapScaling maps){this.maps=Objects.requireNonNull(maps);}
    private void check(){if(Thread.currentThread()!=owner)throw new IllegalStateException("map recipient owner thread");}
    void rememberSavedDecorationLock(int id,StockMapScaling.MapData data,List<StockSavedMapDecorations.Mark> marks,boolean frames){
        check();
        if(id<0||!data.locked()||data.contents().frames()!=null||savedDecorationLocks.containsKey(id)||state.containsKey(id))
            throw new IllegalStateException("not a fresh saved-decoration lock");
        savedDecorationLocks.put(id,new SavedDecorationLock(data,List.copyOf(marks),frames));
    }
    void notePhysicalMapFrame(int id){
        check();if(id>=0){observedPhysicalFrameMaps.add(id);unmanagedFrameMaps.add(id);}
    }
    private void noteManagedFrameObservation(int id){
        check();if(id>=0){
            observedPhysicalFrameMaps.add(id);pendingFrameObservations.merge(id,1,Integer::sum);
        }
    }
    private void completeFrameObservation(int id,boolean managed){
        check();if(id<0){unknownFrameObservation=true;return;}
        observedPhysicalFrameMaps.add(id);
        Integer pending=pendingFrameObservations.get(id);
        if(pending!=null){
            if(pending==1)pendingFrameObservations.remove(id);else pendingFrameObservations.put(id,pending-1);
        }
        if(!managed||pending==null)unmanagedFrameMaps.add(id);
        else managedFrameHistory.add(id);
    }
    boolean savedOnlyLockSource(int id){
        check();
        var current=state.get(id);
        return !refused.contains(id)&&!unreadable.contains(id)&&!observedPhysicalFrameMaps.contains(id)&&
                (current==null||current.decorations.values().stream().toList().equals(current.initialDecorations));
    }
    /** Use the actual negotiated stock tag, never a guessed equipment item. */
    static Set<Integer> hiddenEquipment(calcite.wire.PinnedVanillaRegistrySnapshot registry)throws IOException{
        if(registry==null)return null;
        for(var group:calcite.wire.ConfigurationPackets.readTags(registry.tagPacket())){
            if(!"minecraft:item".equals(group.registry()))continue;
            for(var tag:group.tags())if("minecraft:map_invisibility_equipment".equals(tag.name()))return Set.copyOf(tag.ids());
        }
        return null;
    }
    record Pose(String name,String dimension,double x,double z,float yaw,boolean hidden,OptionalLong gameTime){
        Pose {Objects.requireNonNull(name);Objects.requireNonNull(dimension);Objects.requireNonNull(gameTime);}
        Pose(String name,String dimension,double x,double z,float yaw,boolean hidden){
            this(name,dimension,x,z,yaw,hidden,OptionalLong.empty());
        }
    }
    Carrier open(StockPlayInventoryOwner inventory,BooleanSupplier inPlay){
        return open(inventory,inPlay,()->null);
    }
    Carrier open(StockPlayInventoryOwner inventory,BooleanSupplier inPlay,Supplier<Pose> pose){
        return open(inventory,inPlay,pose,null);
    }
    Carrier open(StockPlayInventoryOwner inventory,BooleanSupplier inPlay,Supplier<Pose> pose,StockDryMapRaster.Read dry){
        return open(inventory,inPlay,pose,dry,inPlay);
    }
    // Native level_slots includes connected dead recipients, while
    // Carriers contains only players in play and not removed.
    Carrier open(StockPlayInventoryOwner inventory,BooleanSupplier inPlay,Supplier<Pose> pose,
                 StockDryMapRaster.Read dry,BooleanSupplier frameAudience){
        check();
        var carrier=new Carrier(Objects.requireNonNull(inventory),Objects.requireNonNull(inPlay),Objects.requireNonNull(pose),dry,
                Objects.requireNonNull(frameAudience));
        carriers.add(carrier);return carrier;
    }

    FrameDrawGuard observeFrameDraw(StockPlayInventoryOwner inventory,BooleanSupplier active,Supplier<Pose> pose){
        check();
        var guard=new FrameDrawGuard(Objects.requireNonNull(inventory),Objects.requireNonNull(active),Objects.requireNonNull(pose));
        frameDrawGuards.add(guard);return guard;
    }
    final class FrameDrawGuard implements AutoCloseable{
        private final StockPlayInventoryOwner inventory;
        private final BooleanSupplier active;
        private final Supplier<Pose> pose;
        private FrameDrawGuard(StockPlayInventoryOwner inventory,BooleanSupplier active,Supplier<Pose> pose){
            this.inventory=inventory;this.active=active;this.pose=pose;
        }
        @Override public void close(){check();frameDrawGuards.remove(this);}
    }
    private static Pose validPose(Pose p){
        return p!=null&&Double.isFinite(p.x())&&Double.isFinite(p.z())&&Float.isFinite(p.yaw())?p:null;
    }

    private static MapStack map(Stack stack){return map(stack,false);}
    private static MapStack map(Stack stack,boolean hand){
        if(stack==null||!mapItem(stack.item()))return null;
        Integer id=null;boolean unsupportedNamed=false;StockItemOrnaments.Mark target=null;
        for(var change:stack.patch()){
            if(change.component()==Component.MAP_ID&&change.value() instanceof NumberValue n)id=n.value();
            if(change.component()==Component.MAP_DECORATIONS&&change.value()!=null){
                // Native exploration_map puts just "+" in its ordinary component.
                // Multi-key and other named inputs remain unadmitted; their
                // compound iteration order is a different compatibility cut.
                if(change.value() instanceof MapMarks marks){
                    if(marks.marks().isEmpty())continue;
                    if(marks.marks().size()==1&&marks.marks().containsKey("+"))
                        target=marks.marks().get("+");
                    else unsupportedNamed=true;
                }else unsupportedNamed=true;
            }
        }
        return id==null||id<0?null:new MapStack(stack.item(),id,unsupportedNamed,hand,target);
    }
    private static List<MapStack> ordinary(PlayerInventory<Stack> inventory,Equipment[] equipment,int selected){
        ArrayList<MapStack> list=null;
        for(int i=0;i<PlayerInventory.SLOTS;i++){
            var row=map(inventory.slot(i,selected),i==selected);
            if(row!=null){if(list==null)list=new ArrayList<>();list.add(row);}
        }
        for(var eq:equipment){
            var row=map(inventory.worn(eq),eq==Equipment.OFFHAND||eq==Equipment.MAINHAND);
            if(row!=null){if(list==null)list=new ArrayList<>();list.add(row);}
        }
        return list==null?List.of():list;
    }

    /** Exactly MAP_ID and one canonical saved explorer '+' mark, no
     * unrelated patches, extra keys, custom labels or fabricated coordinates. */
    static boolean namedFrameStack(Stack stack){
        if(stack==null||!mapItem(stack.item())||stack.patch().size()!=2)return false;
        boolean id=false,mark=false;
        for(var change:stack.patch()){
            if(change.component()==Component.MAP_ID&&change.value() instanceof NumberValue n&&n.value()>=0)id=true;
            else if(change.component()==Component.MAP_DECORATIONS&&change.value() instanceof MapMarks marks&&
                    marks.marks().size()==1&&marks.marks().containsKey("+"))mark=true;
            else return false;
        }
        return id&&mark;
    }
    // Only targets with a saved inventory or proven physical transfer receipt
    // may add marker coordinates, never a newly manufactured client stack.
    record ExplorerTarget(int item,int id,StockItemOrnaments.Mark target){}
    static ExplorerTarget explorerTarget(Stack stack){
        var row=map(stack);
        return row==null||row.target()==null||row.unsupportedNamed()?null:new ExplorerTarget(row.item(),row.id(),row.target());
    }
    static Set<ExplorerTarget> savedExplorerTargets(PlayerInventory<Stack> inv,int selected){
        var out=new HashSet<ExplorerTarget>();
        for(var row:ordinary(inv,TICK,selected))
            if(row.target()!=null&&!row.unsupportedNamed())out.add(new ExplorerTarget(row.item(),row.id(),row.target()));
        return Set.copyOf(out);
    }
    private static boolean supported(StockMapScaling.MapData d){
        return d!=null&&(!d.tracking()||"minecraft:overworld".equals(d.dimension())||"minecraft:the_end".equals(d.dimension())||"minecraft:the_nether".equals(d.dimension()))
                &&d.contents().marks()==null;
    }
    /** True only if even the widest native draw window cannot read a map cell.
     *  A ceiling only shrinks that window. Its x loop is [px-r+1,px+r);
     *  its y loop is [py-r-1,py+r), including row -1 for the slope. Native
     *  advances a private step even on a clipped sweep; no step can read here
     *  and this owner permanently refuses before that step could matter. */
    private static boolean outsideDrawWindow(StockMapScaling.MapData d,Pose p){
        int scale=1<<d.scale(),radius=128/scale;
        // Native floors to saturating i32 before dividing toward zero.
        long px=(int)Math.floor(p.x()-d.centerX())/scale+64L;
        long py=(int)Math.floor(p.z()-d.centerZ())/scale+64L;
        // Leave any case involving native i32 intermediate overflow unsupported.
        if(px-radius<Integer.MIN_VALUE||py-radius-1<Integer.MIN_VALUE
                ||px+radius>Integer.MAX_VALUE||py+radius>Integer.MAX_VALUE)return false;
        return px+radius<=0||px-radius+1>=128||py+radius<=-1||py-radius-1>=128;
    }
    private StockMapScaling.MapData read(int id){
        if(unreadable.contains(id))return null;
        try{return maps.snapshot(id);}
        catch(java.io.UncheckedIOException failed){unreadable.add(id);return null;}
    }
    private MapState get(MapStack row,Carrier carrier)throws IOException {
        int id=row.id();
        if(refused.contains(id))return null;
        var current=read(id);if(!supported(current)){state.remove(id);return null;}
        boolean boundary=current.literalBoundarySource();
        if(boundary&&(unknownFrameObservation||observedPhysicalFrameMaps.contains(id)||
                row.item()!=FILLED_MAP||row.target()!=null||row.unsupportedNamed()||!literalBoundaryCarrier(carrier,id))){
            refused.add(id);state.remove(id);return null;
        }
        if(!current.locked()&&row.hand()){
            // Native calls MapData.update only for an unlocked map in a hand.
            // Its first guard returns before reading any level data on a
            // dimension mismatch. In the same level a fully clipped drawing
            // window also leaves every pixel and banner unchanged.
            var pose=carrier.pose();
            if(pose==null||(current.dimension().equals(pose.dimension())&&!outsideDrawWindow(current,pose)&&
                    !dryEligible(row,current,carrier))){
                // This map must not later resume from a stale saved raster.
                // All actual holders share this refusal for the rest of the owner.
                refused.add(id);state.remove(id);return null;
            }
        }
        var old=state.get(id);
        if(old!=null){
            if(old.data==current&&(!boundary||!old.decorations.containsKey("+")))return old;
            state.remove(id);return null;
        }
        var copied=savedDecorationLocks.get(id);
        if(copied!=null&&copied.data()!=current){refused.add(id);return null;}
        var projection=copied==null?(boundary?StockSavedMapDecorations.readLiteralBoundaryRows(current.contents().banners()):
                StockSavedMapDecorations.readDirect(current.contents())):
                new StockSavedMapDecorations.Projection(copied.initial(),0,0,0);
        if(projection==null){refused.add(id);return null;}
        try{
            var created=new MapState(id,current,projection.marks(),projection.partial());
            if(projection.omittedRows())System.getLogger(StockLockedMapDelivery.class.getName()).log(System.Logger.Level.WARNING,
                    "Saved map {0}: omitted unreadable banner/frame fields ({1}/{2}) from the read-only display",
                    id,projection.omittedBanners(),projection.omittedFrames());
            state.put(id,created);return created;
        }catch(IOException|IllegalArgumentException invalid){
            // A malformed or oversized saved marker must not turn a held map into
            // an owner/connection fault; keep the unsupported map out of this subset.
            refused.add(id);return null;
        }
    }
    private boolean dryEligible(MapStack row,StockMapScaling.MapData map,Carrier carrier){
        var index=map.contents().bannerIndex();
        return carrier.dry!=null&&map.dryRasterSource()&&row.target()==null&&!row.unsupportedNamed()&&
                (index==null||index.listOnly()||treeDrawOwner(row.id(),map,carrier))&&
                (!observedPhysicalFrameMaps.contains(row.id())||
                        managedFrameHistory.contains(row.id())&&!pendingFrameObservations.containsKey(row.id())&&
                                managedDrawOwners(row.id(),map));
    }
    /** New tree-backed live drawing is limited to the already
     * registered ordinary carrier and matching physical draw guard,
     * with the exact existing local banner-check capability. */
    private boolean treeDrawOwner(int id,StockMapScaling.MapData data,Carrier carrier){
        if(!compatibleDrawingCarrier(id,data,carrier)||!ordinaryDrawOwners(id,data))return false;
        if(!treeGuard(data,carrier)||!literalBoundaryCarrier(carrier,id))return false;
        var held=state.get(id);
        if(held!=null&&(held.partialSavedProjection||held.decorations.containsKey("+")))return false;
        for(var candidate:carriers){
            if(candidate.inventory==null||!candidate.inPlay.getAsBoolean())continue;
            for(var row:ordinary(candidate.inventory.inventory(),TICK,candidate.inventory.selected()))
                if(row.id()==id&&(row.item()!=FILLED_MAP||row.target()!=null||row.unsupportedNamed()))return false;
            if(possibleHandDraw(id,data,candidate.inventory,candidate.inPlay,candidate::pose)&&!treeGuard(data,candidate))return false;
        }
        return true;
    }
    private boolean treeGuard(StockMapScaling.MapData data,Carrier carrier){
        if(carrier.dry==null||!data.dimension().equals("minecraft:the_nether")&&!carrier.dry.bannerChecks())return false;
        var pose=carrier.pose();if(pose==null)return false;
        for(var guard:frameDrawGuards)
            if(guard.inventory==carrier.inventory&&guard.active.getAsBoolean()&&pose.equals(validPose(guard.pose.get())))return true;
        return false;
    }
    private boolean draw(MapState held,Carrier carrier,MapStack row){
        if(held.data.locked()||!row.hand())return true;
        var pose=carrier.pose();if(pose==null)return false;
        if(!held.data.dimension().equals(pose.dimension()))return true;
        var h=held.find(carrier);if(h==null)return false;
        int step=++h.drawStep; // native same-level clipped turns still advance this holder's step
        if(outsideDrawWindow(held.data,pose))return true;
        if(!dryEligible(row,held.data,carrier)||!maps.rasterWritable(held.id,held.data))return false;
        var cut=StockDryMapRaster.draw(held.data,held.colors,pose,step,carrier.dry);
        if(cut==null)return false;
        if(!cut.dirty())return true;
        var removed=cut.removed(); // source column order is significant for native tree bins
        var before=held.data;var after=before.withDryRaster(cut.colors(),removed);
        if(after==null||!maps.replaceRaster(held.id,before,after,removed))return false;
        held.data=after;held.colors=cut.colors();
        // The native live decoration insertion order is independent
        // of its saved banner table. A removal dirties every holder
        // even if the removed key was outside display bounds.
        for(var key:cut.removed())held.remove(key);
        if(cut.changed()){
            held.rasterChanged=true;
            for(var recipient:held.holders)recipient.dirtyPixels(cut.minX(),cut.minY(),cut.maxX(),cut.maxY());
        }
        return true;
    }
    /** The actual item-use ingress supplies this one already-verified
     * selected map and physical banner. It never joins a holder or
     * sends anything: the ordinary map recipient turn remains owner. */
    boolean toggleBanner(StockPlayInventoryOwner actor,Stack stack,String dimension,StockDryMapRaster.Banner banner,OptionalLong time)throws IOException{
        check();
        var row=map(stack);
        if(actor==null||!Objects.equals(actor.held(),stack)||row==null||row.item()!=FILLED_MAP||stack.patch().size()!=1||row.target()!=null||row.unsupportedNamed()||
                refused.contains(row.id())||unreadable.contains(row.id())||savedDecorationLocks.containsKey(row.id())||
                unknownFrameObservation||observedPhysicalFrameMaps.contains(row.id())||banner==null)return false;
        var before=read(row.id());
        if(before==null||!before.dimension().equals(dimension)||!before.literalBannerToggleSource()||
                dimension.equals("minecraft:the_nether")&&time.isEmpty())return false;
        var at=new calcite.game.BlockPos(banner.x(),banner.y(),banner.z());
        var after=before.toggleLiteralBanner(at,banner.color(),banner.name());if(after==null)return false;
        var held=state.get(row.id());boolean created=false;
        boolean boundary=before.literalBoundarySource()||after.literalBoundarySource();
        if(boundary&&!literalBoundaryActor(held,actor,row.id()))return false;
        if(!before.locked()&&!unlockedBannerPartner(row.id(),before,after,held,actor,banner))return false;
        if(held==null){
            var saved=StockSavedMapDecorations.read(before.contents());if(saved==null)return false;
            held=new MapState(row.id(),before,saved,false);created=true;
        }else if(held.data!=before||held.partialSavedProjection)return false;
        // A bounded source index alone is not a proof of the native
        // tracked decoration count. All shown decorations bound it
        // from above. Guest/explorer accumulated marks stay out.
        if(held.decorations.containsKey("+"))return false;
        if(boundary){
            // Native tracks(kind) counts the ordinary player map
            // icons (0,6,7) and banner kinds (10..25). This boundary
            // admits no other kinds or recipient lifetime. Both
            // addition and changed-name replacement use tracked_over;
            // same-banner removal bypasses it even above the limit.
            int tracked=0;
            for(var marker:held.decorations.values()){
                int kind=marker.type();
                if(kind!=0&&kind!=6&&kind!=7&&(kind<10||kind>25))return false;
                tracked++;
            }
            if(after.bannerAt(at)!=null&&tracked>256)return false;
        }else if(after.bannerAt(at)!=null&&held.decorations.size()>256)return false;
        if(!maps.replaceBanner(row.id(),before,after,at,banner.color(),banner.name()))return false;
        held.data=after;
        if(after.bannerAt(at)==null)held.remove(banner.key());
        else held.decorate(banner.key(),10+banner.color(),banner.x()+.5,banner.z()+.5,180.0,
                Optional.ofNullable(banner.name()),true,time);
        if(created)state.put(row.id(),held);
        return true;
    }
    private boolean literalBoundaryCarrier(Carrier carrier,int id){
        if(carrier.inventory==null||!carrier.inPlay.getAsBoolean())return false;
        boolean found=false;
        for(var row:ordinary(carrier.inventory.inventory(),TICK,carrier.inventory.selected())){
            if(row.id()!=id)continue;
            if(row.item()!=FILLED_MAP||row.target()!=null||row.unsupportedNamed())return false;
            found=true;
        }
        return found;
    }
    private boolean literalBoundaryActor(MapState held,StockPlayInventoryOwner actor,int id){
        // Do not create a new holding or activate a source just for
        // this boundary mutation. Every existing recipient, including
        // the actual clicking actor, must still be an ordinary
        // active same-ID holder with no named/alternate map source.
        if(held==null||held.partialSavedProjection)return false;
        boolean matched=false;
        for(var h:held.holders){
            if(!literalBoundaryCarrier(h.player,id))return false;
            if(h.player.inventory==actor)matched=true;
        }
        return matched;
    }
    /** Unlocked marker mutation shares the already existing map
     * raster owner; it cannot register a carrier or acquire any draw
     * authority. The clicking actual inventory must have its current
     * holding, its matching active guard, and its admitted read path.
     * Every other potential hand draw remains under the same guard
     * proof. A non-ceiling marker also requires the existing exact
     * banner-check capability, not a pixel-only lambda. */
    private boolean unlockedBannerPartner(int id,StockMapScaling.MapData before,StockMapScaling.MapData after,
            MapState held,StockPlayInventoryOwner actor,StockDryMapRaster.Banner banner){
        if(held==null||held.data!=before||held.partialSavedProjection||!ordinaryDrawOwners(id,after))return false;
        boolean checks=!after.dimension().equals("minecraft:the_nether");
        for(var c:carriers){
            if(checks&&possibleHandDraw(id,after,c.inventory,c.inPlay,c::pose)&&
                    (c.dry==null||!c.dry.bannerChecks()))return false;
        }
        for(var c:carriers){
            if(c.inventory!=actor||held.find(c)==null||!compatibleDrawingCarrier(id,before,c))continue;
            var index=after.contents().bannerIndex();
            if(index!=null&&!index.listOnly()&&!treeDrawOwner(id,after,c))continue;
            var pose=c.pose();boolean matched=false;
            for(var guard:frameDrawGuards)if(guard.inventory==actor&&guard.active.getAsBoolean()&&
                    pose.equals(validPose(guard.pose.get()))){matched=true;break;}
            if(!matched)return false;
            // Reconfirm the same physical clicked coordinate through
            // this exact admitted act of drawing's existing owner.
            return !checks||c.dry.bannerChecks()&&
                    c.dry.banner(before.dimension(),banner)==StockDryMapRaster.BannerMatch.SAME;
        }
        return false;
    }
    private static boolean hasMapId(Stack stack,int id){
        var row=map(stack);return row!=null&&row.id()==id;
    }
    /** Native drawing can only be entered by an actual map in the
     * selected slot or offhand. Different MapItem variants sharing
     * this numeric ID share the same mutable raster hazard. */
    private static boolean possibleHandDraw(int id,StockMapScaling.MapData data,
            StockPlayInventoryOwner inventory,BooleanSupplier active,Supplier<Pose> position){
        if(inventory==null||!active.getAsBoolean())return false;
        var inv=inventory.inventory();int selected=inventory.selected();
        // A distinct saved MAINHAND row has no proven ordinary drawing life.
        if(hasMapId(inv.worn(Equipment.MAINHAND),id))return true;
        if(!hasMapId(inv.slot(selected,selected),id)&&!hasMapId(inv.worn(Equipment.OFFHAND),id))return false;
        var pose=validPose(position.get());
        return pose==null||data.dimension().equals(pose.dimension())&&!outsideDrawWindow(data,pose);
    }
    private boolean possibleFrameRasterDraw(int id,StockMapScaling.MapData data){
        for(var guard:frameDrawGuards)
            if(possibleHandDraw(id,data,guard.inventory,guard.active,guard.pose))return true;
        for(var carrier:carriers)
            if(possibleHandDraw(id,data,carrier.inventory,carrier.inPlay,carrier::pose))return true;
        return false;
    }
    /** Unlocked frame turns cannot themselves draw, but must never
     * republish a stale raster after an unproved ordinary inventory turn.
     * All existing frame/holder owners share the irreversible refusal. */
    private boolean frameRasterSafe(int id,StockMapScaling.MapData data){
        return frameRasterSafe(id,data,false);
    }
    /** A possible drawing hand must be an actual matching ordinary
     * carrier with its owner-local terrain path, not an unbound or
     * detached pre-admission inventory/pose observation. */
    private boolean compatibleDrawingCarrier(int id,StockMapScaling.MapData data,Carrier carrier){
        if(carrier.dry==null||carrier.inventory==null||!carrier.inPlay.getAsBoolean())return false;
        var pose=carrier.pose();
        if(pose==null||!data.dimension().equals(pose.dimension()))return false;
        var inv=carrier.inventory.inventory();
        if(hasMapId(inv.worn(Equipment.MAINHAND),id))return false;
        var selected=map(inv.slot(carrier.inventory.selected(),carrier.inventory.selected()),true);
        var offhand=map(inv.worn(Equipment.OFFHAND),true);
        return (selected==null||selected.id()!=id||selected.target()==null&&!selected.unsupportedNamed())&&
                (offhand==null||offhand.id()!=id||offhand.target()==null&&!offhand.unsupportedNamed());
    }
    private boolean managedDrawOwners(int id,StockMapScaling.MapData data){
        // Managed frame drawing remains strictly tracking-only.
        return data.managedFrameRasterSource()&&ordinaryDrawOwners(id,data);
    }
    private boolean ordinaryDrawOwners(int id,StockMapScaling.MapData data){
        if(!data.dryRasterSource()||unknownFrameObservation||unmanagedFrameMaps.contains(id))
            return false;
        for(var c:carriers)
            if(possibleHandDraw(id,data,c.inventory,c.inPlay,c::pose)&&!compatibleDrawingCarrier(id,data,c))return false;
        for(var guard:frameDrawGuards){
            if(!possibleHandDraw(id,data,guard.inventory,guard.active,guard.pose))continue;
            var pose=validPose(guard.pose.get());boolean matched=false;
            for(var c:carriers)if(c.inventory==guard.inventory&&pose!=null&&pose.equals(c.pose())&&compatibleDrawingCarrier(id,data,c)){
                matched=true;break;
            }
            if(!matched)return false;
        }
        return true;
    }
    private boolean frameRasterSafe(int id,StockMapScaling.MapData data,boolean managed){
        if(data.locked()||!possibleFrameRasterDraw(id,data)||managed&&managedDrawOwners(id,data))return true;
        refused.add(id);state.remove(id);return false;
    }

    /** A deliberately narrow saved-only frame map. Tracking FRAME icons
     * remain out. An unlocked nontracking map may only be published
     * while no actual current hand can possibly read a drawing cell. */
    boolean fixedFrameMapEligible(int id){
        check();
        if(id<0||refused.contains(id)||unreadable.contains(id))return false;
        var copied=savedDecorationLocks.get(id);
        // Banner-only order retention does not add an entity or a
        // recipient; keep the existing locked/nontracking frame gate.
        // The copied old FRAME icon lifetime remains strictly out.
        if(copied!=null&&copied.frames())return false;
        var data=read(id);
        if(copied!=null&&copied.data()!=data)return false;
        if(!supported(data)||data.tracking()||data.contents().frames()!=null)return false;
        if(!data.locked()){
            if(!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(data.dimension()))return false;
            if(!frameRasterSafe(id,data))return false;
        }
        var held=state.get(id);
        return held==null?StockSavedMapDecorations.read(data.contents())!=null:
                !held.partialSavedProjection&&held.data==data&&held.decorations.values().stream().toList().equals(held.initialDecorations);
    }

    /** Replace an existing canonical saved frame only in the map's
     * actual stock dimension. New anchors need the managed receipt
     * path and its reservation; guest labels stay out. In-range draw
     * requires the complete actual managed-holder proof. */
    boolean fixedFrameMapEligible(int id,String dimension,calcite.game.BlockPos anchor){
        return fixedFrameMapEligible(id,dimension,anchor,false);
    }
    private boolean fixedFrameMapEligible(int id,String dimension,calcite.game.BlockPos anchor,boolean managed){
        if(managed){
            var held=state.get(id);
            if(held!=null&&held.namedFrameOwned&&namedFramePlainState(id,dimension,read(id)))return true;
        }
        if(fixedFrameMapEligible(id))return true;
        check();
        if(id<0||refused.contains(id)||unreadable.contains(id)||savedDecorationLocks.containsKey(id))return false;
        var data=read(id);
        if(data==null||!data.dimension().equals(dimension)||!data.replaceableFrameAt(anchor)||
                !frameRasterSafe(id,data,managed)||!maps.frameWritable(id,data))return false;
        var held=state.get(id);
        return held==null||held.data==data&&!held.partialSavedProjection;
    }

    private boolean namedFrameData(int id,String dimension,StockMapScaling.MapData data){
        return id>=0&&!refused.contains(id)&&!unreadable.contains(id)&&!savedDecorationLocks.containsKey(id)&&
                supported(data)&&data.locked()&&data.dimension().equals(dimension)&&!data.literalBoundarySource()&&
                ("minecraft:overworld".equals(dimension)||"minecraft:the_nether".equals(dimension)||"minecraft:the_end".equals(dimension));
    }
    private boolean namedFramePlainState(int id,String dimension,StockMapScaling.MapData data){
        if(!namedFrameData(id,dimension,data)||data.tracking()||data.contents().frames()!=null)return false;
        var held=state.get(id);
        if(held==null)return StockSavedMapDecorations.read(data.contents())!=null;
        if(held.partialSavedProjection||held.data!=data)return false;
        // Native add_named is independent of the saved banner order. No
        // other live projection is admitted by this subset; '+' can only
        // have come from an already proved stock saved inventory/frame.
        int n=0;
        for(var entry:held.decorations.entrySet()){
            if(entry.getKey().equals("+"))continue;
            if(n>=held.initialDecorations.size()||!entry.getValue().equals(held.initialDecorations.get(n++)))return false;
        }
        return n==held.initialDecorations.size();
    }
    private boolean fixedNamedFrameEligible(int id,String dimension,calcite.game.BlockPos anchor,boolean reserve){
        var data=read(id);if(!namedFrameData(id,dimension,data))return false;
        return data.tracking()?(fixedFrameMapEligible(id,dimension,anchor,true)||reserve&&growable(id,dimension,anchor)):
                namedFramePlainState(id,dimension,data);
    }

    // A physical frame reserves one unsaved position during sidecar admission.
    // All column owners of this saved map share this budget; no map changes
    // until an actual due callback has at least one same-level recipient.
    private final Map<Integer,Set<calcite.game.BlockPos>> pendingAnchors=new HashMap<>();
    private boolean growable(int id,String dimension,calcite.game.BlockPos anchor){
        check();
        if(id<0||refused.contains(id)||unreadable.contains(id)||savedDecorationLocks.containsKey(id))return false;
        var data=read(id);
        if(data==null||!data.dimension().equals(dimension)||!data.replaceableFrameSource()||data.frameEntity(anchor)>=0||
                !frameRasterSafe(id,data,true))return false;
        var held=state.get(id);
        if(held!=null&&(held.data!=data||held.partialSavedProjection))return false;
        var pending=pendingAnchors.getOrDefault(id,Set.of());
        return data.canReserveFrames(pending,anchor)&&maps.frameWritable(id,data);
    }
    void bindPhysicalFrames(LiveItemEntities owner,String dimension){
        check();
        var active=new HashMap<Integer,FixedFramePresentation.View>();
        var reservations=new HashSet<Integer>();
        owner.bindFixedMapReceipts(new LiveItemEntities.FixedMapAdmission(){
            public boolean eligible(int id,calcite.game.BlockPos at){
                return fixedFrameMapEligible(id,dimension,at,true)||growable(id,dimension,at);
            }
            public boolean namedEligible(int id,calcite.game.BlockPos at,Stack stack){
                return namedFrameStack(stack)&&fixedNamedFrameEligible(id,dimension,at,true);
            }
        },frame->{
                    var v=active.get(frame.entity());
                    if(v!=null&&v.anchor().equals(frame.anchor())&&v.mapRotation()==frame.rotation()&&v.mapStack()==frame.stack())
                        tickFixedFrame(dimension,frame.stack(),frame,reservations.contains(v.entity()),true);
                },this::noteManagedFrameObservation);
        owner.bindFrameMapObservation(this::completeFrameObservation);
        owner.bindFrameMapLifetime(v->{
            int id=map(v.mapStack()).id();
            if(active.putIfAbsent(v.entity(),v)!=null)throw new IllegalStateException("duplicate live frame id");
            if(growable(id,dimension,v.anchor())){
                pendingAnchors.computeIfAbsent(id,k->new HashSet<>()).add(v.anchor());
                reservations.add(v.entity());
            }else if(!(namedFrameStack(v.mapStack())?fixedNamedFrameEligible(id,dimension,v.anchor(),false):
                    fixedFrameMapEligible(id,dimension,v.anchor(),true))){
                // A physical row accepted before its ID/position
                // reservation was lost is not a proved draw partner.
                unmanagedFrameMaps.add(id);
            }
        },v->{
            if(!active.remove(v.entity(),v)||!reservations.remove(v.entity()))return;
            int id=map(v.mapStack()).id();var positions=pendingAnchors.get(id);
            positions.remove(v.anchor());if(positions.isEmpty())pendingAnchors.remove(id);
        });
    }

    private record FrameCarrier(Carrier carrier,Pose pose,boolean hasMap){}
    void tickFixedFrame(String dimension,Stack stack)throws IOException{tickFixedFrame(dimension,stack,null);}
    void tickFixedFrame(String dimension,LiveItemEntities.FixedMapReceipt frame)throws IOException{
        tickFixedFrame(dimension,frame.stack(),frame);
    }
    private void tickFixedFrame(String dimension,Stack stack,LiveItemEntities.FixedMapReceipt frame)throws IOException{
        tickFixedFrame(dimension,stack,frame,false,false);
    }
    private void tickFixedFrame(String dimension,Stack stack,LiveItemEntities.FixedMapReceipt frame,boolean growth,boolean managed)throws IOException{
        check();Objects.requireNonNull(dimension);
        // The physical fixed-frame admission has normalized count to one.
        // Named coordinates require the live bound physical receipt (no
        // direct callback, client or guest stack can enter this route).
        if(stack==null||stack.count()!=1||!mapItem(stack.item()))return;
        boolean named=managed&&frame!=null&&namedFrameStack(stack);
        if(stack.patch().size()!=1&&!named)return;
        var row=map(stack);
        if(row==null)return;
        if(named&&!namedFrameData(row.id(),dimension,read(row.id())))return;
        if(growth){
            // Recheck the actual cache and save before mutating holder state.
            var data=read(row.id());var prior=state.get(row.id());
            if(refused.contains(row.id())||unreadable.contains(row.id())||savedDecorationLocks.containsKey(row.id())||
                    data==null||!data.dimension().equals(dimension)||!frameRasterSafe(row.id(),data,managed)||
                    !maps.frameWritable(row.id(),data)||
                    prior!=null&&(prior.data!=data||prior.partialSavedProjection))return;
        }else if(!(named?fixedNamedFrameEligible(row.id(),dimension,frame.anchor(),false):
                frame==null?fixedFrameMapEligible(row.id()):fixedFrameMapEligible(row.id(),dimension,frame.anchor(),managed)))return;
        var current=new ArrayList<FrameCarrier>();
        var all=new IdentityHashMap<Carrier,FrameCarrier>();
        for(var c:carriers){
            if(c.inventory==null)continue;
            boolean inPlay=c.inPlay.getAsBoolean(),audience=c.frameAudience.getAsBoolean();
            if(!inPlay&&!audience)continue;
            var at=c.pose();
            if(at==null)continue;
            var found=new FrameCarrier(c,at,c.hasStack(row.item(),row.id()));
            if(inPlay)all.put(c,found);
            // A dead connected recipient is not in Carriers, but native
            // level_slots still ticks the frame by that player's own life.
            // Only a session-bound or actual ordinary-tick packet sink
            // can receive; mere guard observation never joins the roster.
            if(audience&&at.dimension().equals(dimension)&&c.publisher!=null)current.add(found);
        }
        if(current.isEmpty())return;
        var held=get(row,current.getFirst().carrier());
        if(held==null)return;
        boolean settled=false;
        StockMapScaling.MapData validated=null;
        String frameKey=frame==null?null:"frame-"+frame.entity();
        OptionalLong frameTime=frame==null?OptionalLong.empty():OptionalLong.of(frame.gameTime());
        for(var recipient:current){
            settled=held.tickFrame(recipient,all,settled);
            if(held.data.tracking()){
                // Same immutable map before-image and same actual
                // physical frame receipt for this one native due
                // callback: its structural put/CAS is already proved.
                // A re-entrant sink changing the held data identity
                // forces the next recipient to validate again.
                if(frame==null||held.data!=validated&&!commitActualFrame(held,frame,growth)){
                    refused.add(row.id());state.remove(row.id());return;
                }
                validated=held.data;
                // Native adds/replaces the frame's decoration after
                // EACH recipient's holding pass, independently of
                // the durable index mutation or settled list shortcut.
                held.decorate(frameKey,1,frame.anchor().x(),frame.anchor().z(),frame.rotation(),
                        Optional.empty(),true,frameTime);
            }
            // Native add_named follows the holding pass and frame marker
            // on every recipient, and only inserts an absent key.
            if(named){
                var target=row.target();
                if(target!=null&&!held.decorations.containsKey("+"))
                    held.decorate("+",StockItemOrnaments.mapMarkTypeId(target.type()),target.x(),target.z(),target.rotation(),
                            Optional.empty(),true,frameTime);
                held.namedFrameOwned=true;
            }
            var h=held.find(recipient.carrier());
            if(h!=null)held.send(h,recipient.carrier().publisher);
        }
    }

    private boolean commitActualFrame(MapState held,LiveItemEntities.FixedMapReceipt frame,boolean growth){
        frameValidations++;
        var before=held.data;
        boolean add=growth&&before.frameEntity(frame.anchor())<0;
        var after=add?before.insertFrame(frame.anchor(),frame.entity(),frame.rotation()):
                before.replaceFrame(frame.anchor(),frame.entity(),frame.rotation());
        if(after==null)return false;
        if(!after.equals(before)){
            if(!(add?maps.insertFrame(held.id,before,after,frame):maps.replaceFrame(held.id,before,after)))return false;
            int old=before.frameEntity(frame.anchor());
            if(old>=0&&old!=frame.entity())held.remove("frame-"+old);
            held.data=after;
        }
        return true;
    }

    private static final class Holding {
        final Carrier player;
        final String name;
        boolean sent;
        // A new holder has never published the map's decoration
        // generation, so its initial decoration update is dirty.
        long shownGeneration;
        int decorationTick,drawStep;
        int minX=0,minY=0,maxX=127,maxY=127;
        Holding(Carrier player,String name){this.player=player;this.name=name;}
        boolean pixelsDirty(){return minX<=maxX;}
        void dirtyPixels(int x,int y,int lastX,int lastY){
            minX=Math.min(minX,x);minY=Math.min(minY,y);maxX=Math.max(maxX,lastX);maxY=Math.max(maxY,lastY);
        }
        void clearPixels(){minX=minY=128;maxX=maxY=-1;}
    }
    private static final class MapState {
        final int id;
        StockMapScaling.MapData data;
        final ArrayList<Holding> holders=new ArrayList<>();
        // Lookup only: the native holding order and its deliberate
        // skip-next removal loop remain in the independent list.
        final IdentityHashMap<Carrier,Holding> holdingByLife=new IdentityHashMap<>();
        final LinkedHashMap<String,PlayMapPackets.Decoration> decorations=new LinkedHashMap<>();
        long decorationGeneration=1;
        byte[] colors;
        boolean rasterChanged,namedFrameOwned;
        final List<byte[]> initialPacket;
        final List<PlayMapPackets.Decoration> initialDecorations;
        final boolean partialSavedProjection;
        MapState(int id,StockMapScaling.MapData data,List<StockSavedMapDecorations.Mark> saved,boolean partialSavedProjection)throws IOException{
            this.id=id;this.data=data;this.partialSavedProjection=partialSavedProjection;
            // Native reads its saved banners in list order, then saved frames. This
            // phase has no level even on the Nether, so it uses the stored yaw.
            for(var m:saved)decorate(m.key(),m.kind(),m.x(),m.z(),m.yaw(),m.name(),false,OptionalLong.empty());
            initialDecorations=List.copyOf(decorations.values());
            colors=data.contents().colors().value();
            var raster=new PlayMapPackets.ColorPatch(0,0,128,128,colors);
            initialPacket=SharedPlayPackets.forRecipients(List.of(new PlayMapPackets.Update(id,(byte)data.scale(),data.locked(),
                    Optional.of(initialDecorations),Optional.of(raster)).encode()),2);
        }
        Holding find(Carrier carrier){return holdingByLife.get(carrier);}
        private void holding(Carrier carrier,String name){
            if(find(carrier)!=null)return;
            var h=new Holding(carrier,name);holdingByLife.put(carrier,h);holders.add(h);
        }
        private void forget(int i){
            var old=holders.remove(i);
            if(holdingByLife.remove(old.player)!=old)throw new IllegalStateException("map holding life index");
        }
        /** Native setDecorationsDirty marks every current holding.
         * A generation is the identical lazy predicate without a
         * recipient-wide fanout on every framed-map absence removal.
         * A successful decoration send alone acknowledges it. */
        private void decorationsDirty(){
            if(decorationGeneration==Long.MAX_VALUE){
                for(var h:holders)h.shownGeneration=0;
                decorationGeneration=1;
            }else decorationGeneration++;
        }
        private void remove(String key){decorations.remove(key);decorationsDirty();}
        private boolean nether(){return "minecraft:the_nether".equals(data.dimension());}
        private void mark(String name,Pose pose,OptionalLong time){
            decorate(name,0,pose.x(),pose.z(),pose.yaw(),Optional.empty(),true,time);
        }
        private void decorate(String key,int kind,double x,double z,double yaw,Optional<Tag> label,
                boolean inLevel,OptionalLong time){
            float scale=(float)(1<<data.scale());
            float dx=(float)(x-data.centerX())/scale,dz=(float)(z-data.centerZ())/scale;
            if(dx < -63F||dx > 63F||dz < -63F||dz > 63F){
                if(kind==0){
                    if(Math.abs(dx)<320F&&Math.abs(dz)<320F)kind=6;
                    else if(data.unlimited())kind=7;
                    else{remove(key);return;}
                }else if(!data.unlimited()){remove(key);return;}
            }
            int rotation;
            if(nether()&&inLevel){
                // Native Level.time_now is the *ticking* carrier's level game_time,
                // even when the other holder whose icon is updated is in the Nether.
                int step=(int)(time.orElseThrow()/10L);
                rotation=((step*step*34187121+step*121)>>15)&15;
            }else {
                rotation=(int)((yaw+(yaw<0?-8D:8D))*16D/360D)&15;
            }
            var marker=new PlayMapPackets.Decoration(kind,coordinate(dx),coordinate(dz),(byte)rotation,label);
            if(!marker.equals(decorations.put(key,marker)))decorationsDirty();
        }
        private static byte coordinate(float value){
            if(value<=-63F)return (byte)-128;
            if(value>=63F)return (byte)127;
            return (byte)(int)((double)(value*2F)+.5D);
        }
        boolean tick(Carrier carrier,MapStack row){
            var target=row.target();
            var current=carrier.pose();
            if(data.tracking()&&(current==null||nether()&&current.gameTime().isEmpty()))return false;
            // Nether target rotation is computed from the ticking carrier's
            // actual level time, even on a map that doesn't track players.
            if(target!=null&&nether()&&!decorations.containsKey("+")&&
                    (current==null||current.gameTime().isEmpty()))return false;
            holding(carrier,current==null?"":current.name());
            // The native ordered removal deliberately advances past the next slot
            // after removal, including when its decoration was already absent.
            for(int i=0;i<holders.size();i++){
                var h=holders.get(i);
                // Native Carrier.seen uses the particular MapItem and its ID,
                // even though MapData/holding state is shared by map ID.
                boolean gone=h.player!=carrier&&!h.player.has(row.item(),id);
                if(gone){forget(i);remove(h.name);continue;}
                var at=h.player==carrier?current:h.player.pose();
                if(data.tracking()){
                    if(at==null)return false;
                    if(data.dimension().equals(at.dimension()))mark(h.name,at,current.gameTime());
                }
                // Native removes another hidden holder's decoration even on
                // non-tracking maps (and the remove dirties the list even if absent).
                if(at!=null&&at.hidden()&&h.player!=carrier)remove(h.name);
            }
            // Native add_named is last, and only absent keys are added.
            // A later copy of the stack without this component does not erase it.
            // "+" is disjoint from real player names and saved banner/frame keys.
            if(target!=null&&!decorations.containsKey("+"))
                decorate("+",StockItemOrnaments.mapMarkTypeId(target.type()),target.x(),target.z(),target.rotation(),
                        Optional.empty(),true,current==null?OptionalLong.empty():current.gameTime());
            return true;
        }
        boolean tickFrame(FrameCarrier recipient,Map<Carrier,FrameCarrier> all,boolean settled){
            var carrier=recipient.carrier();
            holding(carrier,recipient.pose().name());
            // Native getHoldingPlayer then removes even an absent own icon
            // when the recipient doesn't hold a matching ordinary map.
            if(!recipient.hasMap())remove(recipient.pose().name());
            boolean still=!recipient.pose().hidden()&&all.containsKey(carrier);
            // The native settled fast path is valid only when the preceding
            // frame recipient saw no departed or hidden holder.
            if(!settled)for(int i=0;i<holders.size();i++){
                var h=holders.get(i);
                var other=h.player==carrier?recipient:all.get(h.player);
                if(other==null){forget(i);remove(h.name);still=false;continue;}
                if(other.pose().hidden()){
                    still=false;
                    if(h.player!=carrier)remove(h.name);
                }
            }
            // A frame tick doesn't add player icons. The managed
            // physical frame supplies its marker after this holder pass.
            return still;
        }

        private PlayMapPackets.ColorPatch patch(Holding h){
            int width=h.maxX-h.minX+1,height=h.maxY-h.minY+1;
            byte[] pixels=new byte[width*height];
            for(int row=0;row<height;row++)System.arraycopy(colors,h.minX+(h.minY+row)*128,pixels,row*width,width);
            return new PlayMapPackets.ColorPatch(h.minX,h.minY,width,height,pixels);
        }
        boolean send(Holding h,Predicate<List<byte[]>> output)throws IOException{
            boolean dirty=h.shownGeneration!=decorationGeneration;
            boolean show=dirty&&h.decorationTick%5==0,pixelsDirty=h.pixelsDirty();
            if(!pixelsDirty&&!show){if(dirty)h.decorationTick++;return true;}
            List<byte[]> group;
            if(!rasterChanged&&!h.sent&&show&&initialDecorations.equals(List.copyOf(decorations.values())))group=initialPacket;
            else {
                var dec=show?Optional.of(List.copyOf(decorations.values())):Optional.<List<PlayMapPackets.Decoration>>empty();
                var pixels=pixelsDirty?Optional.of(patch(h)):Optional.<PlayMapPackets.ColorPatch>empty();
                group=List.of(new PlayMapPackets.Update(id,(byte)data.scale(),data.locked(),dec,pixels).encode());
            }
            if(!output.test(group))return false;
            h.sent=true;
            if(pixelsDirty)h.clearPixels();
            if(dirty)h.decorationTick++;
            if(show)h.shownGeneration=decorationGeneration;
            return true;
        }
    }

    final class Carrier implements AutoCloseable {
        private StockPlayInventoryOwner inventory;
        private BooleanSupplier inPlay;
        private Supplier<Pose> position;
        private Predicate<List<byte[]>> publisher;
        private StockDryMapRaster.Read dry;
        private BooleanSupplier frameAudience;
        private Carrier(StockPlayInventoryOwner inventory,BooleanSupplier inPlay,Supplier<Pose> position,StockDryMapRaster.Read dry,
                        BooleanSupplier frameAudience){
            this.inventory=inventory;this.inPlay=inPlay;this.position=position;this.dry=dry;this.frameAudience=frameAudience;
        }
        private Pose pose(){
            if(position==null)return null;
            return validPose(position.get());
        }
        private boolean has(int item,int id){
            return inventory!=null&&inPlay.getAsBoolean()&&hasStack(item,id);
        }
        // Native own Carrier fallback does not use the roster filter.
        private boolean hasStack(int item,int id){
            var inv=inventory.inventory();
            for(int i=0;i<PlayerInventory.SLOTS;i++){
                var row=map(inv.slot(i,0));if(row!=null&&row.item()==item&&row.id()==id)return true;
            }
            for(var eq:SEND){
                var row=map(inv.worn(eq));if(row!=null&&row.item()==item&&row.id()==id)return true;
            }
            return false;
        }
        // The authenticated prepared Play session may have an actual
        // same-level frame turn before its first ordinary inventory tick.
        // Acquisition of this sink alone does not tick or admit a map,
        // and frameAudience still guards every individual callback.
        void bindFramePublisher(Predicate<List<byte[]>> output){
            check();if(inventory==null||publisher!=null)throw new IllegalStateException("map frame sink already bound or closed");
            publisher=Objects.requireNonNull(output);
        }
        /** One ordinary inventory tick and its own successful packet publications. */
        void tick(Predicate<List<byte[]>> output)throws IOException{
            check();Objects.requireNonNull(output);
            if(inventory==null||!inPlay.getAsBoolean())return;
            publisher=output;
            var inv=inventory.inventory();
            int selected=inventory.selected();
            var order=ordinary(inv,TICK,selected);
            // A separate saved mainhand equipment row isn't part of this subset.
            var keptMain=map(inv.worn(Equipment.MAINHAND));
            if(keptMain!=null&&read(keptMain.id())!=null){refused.add(keptMain.id());state.remove(keptMain.id());}
            if(order.isEmpty())return;
            for(var row:order){
                if(row.unsupportedNamed()||row.target()!=null&&!inventory.savedExplorerTarget(new ExplorerTarget(row.item(),row.id(),row.target()))){
                    // Named decorations accumulate in native map state, so a later
                    // bare stack may not make this map decoration-free again.
                    if(read(row.id())!=null){refused.add(row.id());state.remove(row.id());}
                }
                if(keptMain!=null&&row.id()==keptMain.id())continue;
                var held=get(row,this);
                if(held!=null&&(!held.tick(this,row)||!draw(held,this,row))){
                    // A missing authoritative position/visibility receipt must not
                    // expose a stale or guessed icon to another connection.
                    refused.add(row.id());state.remove(row.id());
                }
            }
            for(var row:ordinary(inv,SEND,selected)){
                if(keptMain!=null&&row.id()==keptMain.id())continue;
                var held=state.get(row.id());
                if(held==null)continue;
                var h=held.find(this);
                // Mark the receipt only after the live owner's ordinary send accepts it.
                if(h!=null&&!held.send(h,output))return;
            }
        }
        @Override public void close(){check();carriers.remove(this);inventory=null;inPlay=null;position=null;publisher=null;dry=null;frameAudience=null;}
    }
}
