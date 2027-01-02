package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayItemUsePackets;
import calcite.wire.PackedVelocity;
import calcite.world.StockItemData;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.function.Consumer;

/** Survival fall-flying requests and rockets attached to the admitted player. */
final class LiveGliding {
    static final int COMMAND=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,"player_command");
    @FunctionalInterface interface Items { LiveItemEntities get()throws IOException; }
    @FunctionalInterface interface Wake { void run()throws IOException; }
    @FunctionalInterface interface GlidePost { void post(Vec3 at)throws IOException; }
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals vitals;
    private final Items items;
    private final int entity;
    private Wake wake=()->{};
    private java.util.function.Supplier<java.util.random.RandomGenerator> playerRandom=java.util.concurrent.ThreadLocalRandom::current;
    private GlidePost glidePost=ignored->{};
    private int fallFlyTicks;
    LiveGliding withNativeCadence(java.util.function.Supplier<java.util.random.RandomGenerator> random,GlidePost post){
        playerRandom=java.util.Objects.requireNonNull(random);glidePost=java.util.Objects.requireNonNull(post);return this;
    }
    LiveGliding withWake(Wake wake){this.wake=java.util.Objects.requireNonNull(wake);return this;}
    LiveGliding(StockPlayInventoryOwner inventory,StockPlayVitals vitals,Items items,int entity){
        this.inventory=inventory;this.vitals=vitals;this.items=items;this.entity=entity;
    }
    void command(byte[] body,PlayMotionBinding motion,TicketedStockLevel level,Consumer<byte[]> out)throws IOException {
        var r=new PacketReader(body);if(r.varInt()!=COMMAND)throw new IOException("not a player command");
        r.varInt();int action=r.ordinal(7);r.varInt();r.finish();
        var p=motion.snapshot();
        if(p.loaded()&&(action==1||action==2))motion.observeStockSprintCommand(action==1);
        if(!p.loaded()||p.awaitingTeleport()||!p.profile().body().alive())return;
        if(action==2&&p.profile().posture().sleeping()){wake.run();return;}
        if(action==6)set(motion,!p.profile().body().gliding()&&canGlide(p,level),out);
    }
    private boolean canGlide(AuthoritativeMovement.Snapshot p,TicketedStockLevel level){
        var b=p.profile().body();
        if(!b.alive()||p.physics().onGround()||p.profile().posture().riding()||b.levitation()||p.profile().abilities().flying())return false;
        if(inventory.stockGlider()==null)return false;
        var box=p.box().deflate(1e-5);var registry=VanillaWorldRegistries.v26_4_1();
        for(int y=(int)Math.floor(box.minY());y<Math.ceil(box.maxY());y++)
            for(int z=(int)Math.floor(box.minZ());z<Math.ceil(box.maxZ());z++)
                for(int x=(int)Math.floor(box.minX());x<Math.ceil(box.maxX());x++){
                    var state=level.block(new BlockPos(x,y,z));if(state.isEmpty())return false;
                    String text=registry.commandText(state.getAsInt());
                    if(text.startsWith("minecraft:water[")||text.startsWith("minecraft:lava[")
                            ||text.startsWith("minecraft:bubble_column"))return false;
                }
        return true;
    }
    private void set(PlayMotionBinding motion,boolean enabled,Consumer<byte[]> out)throws IOException {
        if(motion.snapshot().profile().body().gliding()==enabled)return;
        motion.gliding(enabled);out.accept(vitals.glideMetadata(entity,motion.snapshot()));
    }
    void use(byte[] body,PlayMotionBinding motion,Consumer<byte[]> out)throws IOException {
        var packet=PlayItemUsePackets.read(body);var p=motion.snapshot();var stack=inventory.held();
        if(packet.hand()!=0||packet.sequence()<0||!p.loaded()||p.awaitingTeleport()||!p.profile().body().gliding()
                ||stack==null||!StockItemData.name(stack.item()).equals("minecraft:firework_rocket")
                ||inventory.cooling(stack))return;
        var world=items.get();if(world==null||!world.launchFirework(stack,p.position(),java.util.concurrent.ThreadLocalRandom.current(),entity))return;
        if(p.profile().mode()!=AuthoritativeMovement.Mode.CREATIVE&&!inventory.consumeHeld(stack))
            throw new IllegalStateException("held rocket changed while attaching");
        inventory.startUseCooldown(stack,out);
    }
    void tick(PlayMotionBinding motion,TicketedStockLevel level,Consumer<byte[]> out)throws IOException {
        var p=motion.snapshot();var world=items.get();
        if(world!=null)world.followFireworks(entity,p);
        if(!p.profile().body().gliding()){fallFlyTicks=0;return;}
        vitals.clampGlidingFall(p.physics().velocity().y());
        if(!canGlide(p,level)){set(motion,false,out);fallFlyTicks=0;return;}
        int next=++fallFlyTicks;
        if(next%10==0){
            if((next/10)%2==0){
                var chest=inventory.stockGlider();
                if(chest==null)return;
                // Native Util.getRandom consumes the singleton choice draw.
                playerRandom.get().nextInt(1);
                if(inventory.wearStockGlider(chest))inventory.broadcastCommandInventory(out);
            }
            glidePost.post(p.position());
        }
        if(world==null||world.attachedFireworks(entity)==0)return;
        double yaw=Math.toRadians(p.facing().yaw()),pitch=Math.toRadians(p.facing().pitch());
        double lx=-Math.sin(yaw)*Math.cos(pitch),ly=-Math.sin(pitch),lz=Math.cos(yaw)*Math.cos(pitch);
        var v=p.physics().velocity();
        for(int n=world.attachedFireworks(entity);n>0;n--)
            v=new Vec3(v.x()+lx*.1+(lx*1.5-v.x())*.5,v.y()+ly*.1+(ly*1.5-v.y())*.5,v.z()+lz*.1+(lz*1.5-v.z())*.5);
        motion.velocity(v);
        out.accept(PlayEntityPackets.write(new PlayEntityPackets.Velocity(entity,false,new PackedVelocity.Vec(v.x(),v.y(),v.z()))));
    }
}
