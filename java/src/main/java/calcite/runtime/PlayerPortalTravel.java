package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.NetherPortalGeometry;
import calcite.world.PortalGeometry;
import calcite.world.StockGameRules;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;

/** Player portal contact and destination preparation, owned by the world tick. */
final class PlayerPortalTravel {
    private static final String OVER="minecraft:overworld", NETHER="minecraft:the_nether", END="minecraft:the_end";
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    enum Kind { NETHER, END }
    private final Progress progress=new Progress();
    private String contactDimension;

    static final class Progress {
        private static final int PLAYER_COOLDOWN=10;
        private Kind kind;
        private int ticks,cooldown;

        boolean tick(Kind touching,int wait) {
            if(cooldown>0)cooldown--;
            if(touching!=null&&cooldown>0) {
                cooldown=PLAYER_COOLDOWN;
                return false;
            }
            if(touching==null) {
                ticks=Math.max(0,ticks-4);
                if(ticks==0)kind=null;
                return false;
            }
            if(kind!=touching) {
                kind=touching;
                ticks=0;
            }
            // the native portal checks the number of elapsed ticks before counting this tick
            if(ticks>=wait)return true;
            ticks++;
            return false;
        }

        void finished(boolean moved) {
            kind=null;
            ticks=0;
            if(moved)cooldown=PLAYER_COOLDOWN;
        }
    }

    static int waitForNether(StockGameRules rules,AuthoritativeMovement.Mode mode) {
        boolean invulnerable=mode==AuthoritativeMovement.Mode.CREATIVE||mode==AuthoritativeMovement.Mode.SPECTATOR;
        return rules.value(invulnerable?"players_nether_portal_creative_delay":"players_nether_portal_default_delay");
    }

    static boolean allowsNetherDestination(StockGameRules rules,String destination) {
        return !NETHER.equals(destination)||rules.flag("allow_entering_nether_using_portals");
    }
    private java.util.concurrent.CompletableFuture<Optional<BlockPos>> lookup;
    private String lookupDimension;
    private BlockPos lookupOrigin, selected;
    private final java.util.Set<BlockPos> rejected=new java.util.HashSet<>();

    private void clearLookup() {
        if(lookup!=null)lookup.cancel(false);
        lookup=null;lookupDimension=null;lookupOrigin=null;selected=null;rejected.clear();
    }
    private PreparedCohortService.Transfer pending;
    private volatile Vec3 arrival;
    private volatile PreparedCohortService.Transfer arrivalRequest;

    Optional<Vec3> arrival(PreparedCohortService.Transfer request) {
        return request==arrivalRequest?Optional.ofNullable(arrival):Optional.empty();
    }
    void finished(PreparedCohortService.Transfer request,boolean moved) {
        if(request!=pending)return;
        pending=null; arrivalRequest=null; arrival=null; clearLookup();
        progress.finished(moved);
    }
    private String name(int state) {
        String text=registry.commandText(state);
        int bracket=text.indexOf('[');
        return bracket<0?text:text.substring(0,bracket);
    }
    private boolean portal(int state) {return registry.blockType(state)==registry.blockTypeId("minecraft:nether_portal");}
    private boolean alongX(int state) {return registry.commandText(state).contains("axis=x");}
    private boolean air(int state) {
        int type=registry.blockType(state);
        return type==registry.blockTypeId("minecraft:air")||type==registry.blockTypeId("minecraft:cave_air")
                ||type==registry.blockTypeId("minecraft:void_air");
    }
    private int state(String name) {return registry.blockStates().decode(new StringTag(name));}
    private int portalState(boolean x) {
        return registry.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:nether_portal"),
                "properties",new CompoundTag(Map.of("axis",new StringTag(x?"x":"z"))))));
    }
    private static int blockAt(java.util.Map<calcite.world.ChunkPos,calcite.world.WorldChunk> chunks,int x,int y,int z) {
        var chunk=chunks.get(new calcite.world.ChunkPos(x>>4,z>>4));
        return chunk==null||y<chunk.minY()||y>=chunk.maxYExclusive()?-1:chunk.block(x&15,y,z&15);
    }
    private record Contact(BlockPos at, boolean nether, boolean x) {}
    private Contact touching(TicketedStockLevel level,AuthoritativeMovement.Snapshot motion) {
        var box=motion.box();
        for(int y=(int)Math.floor(box.minY());y<Math.ceil(box.maxY());y++)
            for(int z=(int)Math.floor(box.minZ());z<Math.ceil(box.maxZ());z++)
                for(int x=(int)Math.floor(box.minX());x<Math.ceil(box.maxX());x++) {
                    var p=new BlockPos(x,y,z);var value=level.block(p);
                    if(value.isEmpty())continue;
                    int s=value.getAsInt();String n=name(s);
                    if(n.equals("minecraft:nether_portal")) {
                        boolean axis=alongX(s);
                        var shape=new calcite.game.Aabb(x+(axis?0:.375),y,z+(axis?.375:0),
                                x+(axis?1:.625),y+1,z+(axis?.625:1));
                        if(box.intersects(shape))return new Contact(p,true,axis);
                    }else if(n.equals("minecraft:end_portal")&&box.intersects(
                            new calcite.game.Aabb(x,y+.375,z,x+1,y+.75,z+1)))
                        return new Contact(p,false,true);
                }
        return null;
    }
    private PortalGeometry.Rect rectangle(TicketedStockLevel level,BlockPos p,boolean x) {
        var initial=level.block(p);
        if(initial.isEmpty())return null;
        int wanted=initial.getAsInt();
        return PortalGeometry.largestRectangle((a,b,c)->level.block(new BlockPos(a,b,c)).orElse(-1)==wanted,
                p.x(),p.y(),p.z(),x,21,21);
    }
    Optional<PreparedCohortService.Transfer> poll(java.util.UUID player,String dimension,
            AuthoritativeMovement.Snapshot motion,PreparedCohortService.TicketedWorld world,
            calcite.wire.PlayLevelInfoPackets.Spawn spawn,calcite.world.SavedWorldStart saved,
            java.util.concurrent.Executor storage)throws IOException {
        if(pending!=null)return Optional.empty();
        if(!motion.loaded()||motion.awaitingTeleport()||!motion.profile().body().alive()
                ||motion.profile().posture().riding()||motion.profile().posture().sleeping())return Optional.empty();
        var source=world.level(dimension);
        var c=touching(source,motion);
        if(!dimension.equals(contactDimension)){
            progress.finished(false);
            contactDimension=dimension;
            clearLookup();
        }
        if(c==null){progress.tick(null,0);clearLookup();return Optional.empty();}
        String destination=c.nether()?(dimension.equals(OVER)?NETHER:dimension.equals(NETHER)?OVER:null):
                (dimension.equals(OVER)?END:dimension.equals(END)?OVER:null);
        if(destination==null){progress.tick(null,0);clearLookup();return Optional.empty();}
        var rules=c.nether()?world.stockGameRules():null;
        if(rules!=null&&!allowsNetherDestination(rules,destination)){
            progress.finished(false);
            clearLookup();
            return Optional.empty();
        }
        int delay=rules==null?0:waitForNether(rules,motion.profile().mode());
        if(!progress.tick(c.nether()?Kind.NETHER:Kind.END,delay))return Optional.empty();
        var pos=motion.position();
        int tx,ty,tz;
        if(c.nether()) {
            double scale=destination.equals(NETHER)?.125:8;
            tx=(int)Math.floor(Math.clamp(pos.x()*scale,-29999984,29999984));
            tz=(int)Math.floor(Math.clamp(pos.z()*scale,-29999984,29999984));
            ty=(int)Math.floor(pos.y());
        }else if(destination.equals(END)){tx=100;ty=50;tz=0;}
        else{tx=spawn.pos().pos().x();ty=spawn.pos().pos().y();tz=spawn.pos().pos().z();}
        if(c.nether()) {
            var origin=new BlockPos(tx,ty,tz);
            if(!destination.equals(lookupDimension)||!origin.equals(lookupOrigin)){
                clearLookup();lookupDimension=destination;lookupOrigin=origin;
            }
            if(lookup==null) {
                String dim=destination;
                int radius=destination.equals(NETHER)?16:128;
                var excluded=java.util.Set.copyOf(rejected);
                lookup=java.util.concurrent.CompletableFuture.supplyAsync(()->{
                    try{return saved.findPortal(dim,origin,radius,excluded);}
                    catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
                },storage);
            }
            if(!lookup.isDone())return Optional.empty();
            try { selected=lookup.join().orElse(null); }
            catch(java.util.concurrent.CompletionException failure){
                lookup=null;throw new IOException("portal POI search failed",failure.getCause());
            }
        }else clearLookup();
        var target=world.level(destination);
        int ticketX=selected==null?tx:selected.x(),ticketZ=selected==null?tz:selected.z();
        target.portalTicket(new calcite.world.ChunkPos(ticketX>>4,ticketZ>>4));
        var center=new calcite.world.ChunkPos(ticketX>>4,ticketZ>>4);
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)
            if(!target.available(new calcite.world.ChunkPos(center.x()+dx,center.z()+dz)))return Optional.empty();
        if(selected!=null) {
            var observed=target.block(selected);
            if(observed.isEmpty()||!portal(observed.getAsInt())||
                    saved.liveBorder(destination).distance(selected.x()+.5,selected.z()+.5)<=0) {
                rejected.add(selected);selected=null;lookup=null;
                return Optional.empty();
            }
        }
        Vec3 exit;var facing=motion.facing();
        if(c.nether()){
            var hooks=world.liveHooks(destination).orElseThrow(()->new IOException("portal destination has no block owner"));
            // Search the loaded destination columns for the closest portal block.
            BlockPos best=selected;double distance=Double.POSITIVE_INFINITY;
            int min=destination.equals(OVER)?-64:0,max=destination.equals(OVER)?320:256;
            if(best==null)for(int cx=center.x()-1;cx<=center.x()+1;cx++)for(int cz=center.z()-1;cz<=center.z()+1;cz++){
                var chunk=target.editable(new calcite.world.ChunkPos(cx,cz));
                if(chunk.isEmpty())continue;
                var terrain=chunk.orElseThrow().world();
                for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                    int wx=(cx<<4)+x,wz=(cz<<4)+z;
                    if(Math.abs(wx-tx)>16||Math.abs(wz-tz)>16)continue;
                    for(int y=min;y<max;y++){
                        int s=terrain.block(x,y,z);
                        if(!portal(s))continue;
                        double d=(double)(wx-tx)*(wx-tx)+(double)(y-ty)*(y-ty)+(double)(wz-tz)*(wz-tz);
                        if(d<distance){distance=d;best=new BlockPos(wx,y,wz);}
                    }
                }
            }
            if(best==null){
                // Build the standard frame on a safe supported site near the scaled target.
                boolean axis=c.x();BlockPos base=null;
                var terrain=new java.util.HashMap<calcite.world.ChunkPos,calcite.world.WorldChunk>();
                for(int cx=center.x()-2;cx<=center.x()+2;cx++)for(int cz=center.z()-2;cz<=center.z()+2;cz++) {
                    var at=new calcite.world.ChunkPos(cx,cz);
                    var chunk=target.editable(at);
                    if(chunk.isPresent())terrain.put(at,chunk.orElseThrow().world());
                }
                for(int radius=0;radius<=16&&base==null;radius++)
                    for(int dx=-radius;dx<=radius&&base==null;dx++)for(int dz=-radius;dz<=radius&&base==null;dz++){
                        if(Math.max(Math.abs(dx),Math.abs(dz))!=radius)continue;
                        int x=tx+dx,z=tz+dz;
                        for(int dy=0;dy<max-min&&base==null;dy++){
                            int y=ty+(dy%2==0?dy/2:-(dy+1)/2);
                            if(y<min+2||y+4>=max)continue;
                            int foot=blockAt(terrain,x,y,z),floor=blockAt(terrain,x,y-1,z);
                            if(foot<0||floor<0||!air(foot)||air(floor))continue;
                            boolean ok=true;
                            for(int a=-1;a<=2&&ok;a++)for(int h=-1;h<=3&&ok;h++)
                                for(int f=-1;f<=1;f++){
                                    int v=blockAt(terrain,x+(axis?a:f),y+h,z+(axis?f:a));
                                    if(v<0||(h==-1?air(v):!air(v))) {ok=false;break;}
                                }
                            if(ok)base=new BlockPos(x,y,z);
                        }
                    }
                if(base==null)base=new BlockPos(tx,Math.clamp(ty,min+3,max-10),tz);
                int obs=state("minecraft:obsidian"),ps=portalState(axis);
                for(int a=-1;a<=2;a++)for(int h=-1;h<=3;h++){
                    var p=base.offset(axis?a:0,h,axis?0:a);
                    boolean frame=a==-1||a==2||h==-1||h==3;
                    hooks.world().replace(p,frame?obs:ps,2);
                }
                best=base;
            }
            int destState=target.block(best).orElseThrow();
            boolean destX=alongX(destState);
            var r=rectangle(source,c.at(),c.x());
            var out=rectangle(target,best,destX);
            if(r==null||out==null||out.width()==0||out.height()==0)return Optional.empty();
            float width=motion.profile().body().pose().width(motion.profile().body().scale());
            float height=motion.profile().body().pose().height(motion.profile().body().scale());
            var from=new NetherPortalGeometry.Rectangle(r.x(),r.y(),r.z(),r.width(),r.height());
            var to=new NetherPortalGeometry.Rectangle(out.x(),out.y(),out.z(),out.width(),out.height());
            var offset=NetherPortalGeometry.relativePosition(from,c.x(),pos,width,height);
            exit=NetherPortalGeometry.exitTarget(to,destX,offset,width,height);
            if(c.x()!=destX)facing=new AuthoritativeMovement.Angles(facing.yaw()+90,facing.pitch());
        }else{
            if(destination.equals(END)){
                var hooks=world.liveHooks(destination).orElseThrow(()->new IOException("end destination has no block owner"));
                int obs=state("minecraft:obsidian"),empty=state("minecraft:air");
                for(int x=98;x<=102;x++)for(int z=-2;z<=2;z++)for(int y=49;y<=52;y++)
                    hooks.world().replace(new BlockPos(x,y,z),y==49?obs:empty,2);
                exit=new Vec3(100.5,50,0.5);
                facing=new AuthoritativeMovement.Angles(90,0);
            }else exit=new Vec3(tx+.5,ty,tz+.5);
        }
        var feet=new BlockPos((int)Math.floor(exit.x()),(int)Math.floor(exit.y()),(int)Math.floor(exit.z()));
        pending=new PreparedCohortService.Transfer(player,destination,new calcite.world.BlockPos(feet.x(),feet.y(),feet.z()),facing,Optional.empty());
        arrival=exit;arrivalRequest=pending;
        return Optional.of(pending);
    }
}
