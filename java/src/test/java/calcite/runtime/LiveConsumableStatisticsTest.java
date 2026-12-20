package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.BodyKinematics;
import calcite.game.MovementCollisionWorld;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.MinecraftProtocol.State;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.PlayItemUsePackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class LiveConsumableStatisticsTest {
    private static final String USED="minecraft:used", APPLE="minecraft:apple";
    private record SoundState(int count,int food,int held) {}

    public static void main(String[] args)throws Exception {
        var saved=new CompoundTag(Map.of("foodLevel",new IntTag(8)));
        var inv=new StockPlayInventoryOwner(saved,0,()->true);
        var vitals=new StockPlayVitals(saved);
        var stats=new PlayerStatistics(true);
        inv.bindStatistics(stats);
        var sounds=new ArrayList<SoundState>();
        int soundId=PacketRegistry.id(State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"sound_entity");
        var world=new LiveStockItemUseWorld(inv,vitals,1,body->{
            try{
                if(new PacketReader(body).varInt()==soundId){
                    require(PlaySoundPackets.decode(body) instanceof PlaySoundPackets.FromEntity sound
                            &&sound.holder().equals(new PlaySoundPackets.Direct("minecraft:entity.generic.eat",Optional.empty()))
                            &&sound.entity()==1&&sound.source()==PlaySoundPackets.Source.PLAYERS,"ordinary apple sound packet");
                    sounds.add(new SoundState(stats.value(USED,APPLE),vitals.status().food(),inv.held().count()));
                }
            }catch(java.io.IOException e){throw new AssertionError(e);}
        });
        var geometry=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb a,MovementCollisionWorld.Query q){
                return List.of();
            }
            public boolean isAir(AuthoritativeMovement.Snapshot s,BlockPos pos){return true;}
        };
        var motion=new AuthoritativeMovement(new MovementCollisionWorld(geometry),new Vec3(.5,64,.5),
                new AuthoritativeMovement.Angles(0,0));
        motion.markLoaded();
        var use=new PlayItemUseIngress(world,new PlayMotionBinding(motion,()->AuthoritativeMovement.Rules.DEFAULT,()->true),null);
        use.attach();

        var paper=new Stack(StockItemData.id("minecraft:paper"),1,List.of());
        var apples=new Stack(StockItemData.id(APPLE),2,List.of());
        int duration=world.consumable(apples).ticks();
        inv.inventory().setMenuSlot(36,paper);
        start(use);
        ticks(use,duration);
        require(paper.equals(inv.held())&&stats.takeDirty().isEmpty(),"non-consumable does not count");

        inv.inventory().setMenuSlot(36,apples);
        start(use);
        ticks(use,duration/2);
        var release=new PlayBlockActionPackets.PlayerAction(6,0,1,1);
        require(use.release(PlayBlockActionPackets.ACTION_PACKET_ID,PlayBlockActionPackets.writeAction(release)),"release input");
        ticks(use,duration);
        require(apples.equals(inv.held())&&stats.takeDirty().isEmpty(),"interrupted use does not count");

        start(use);
        ticks(use,duration/2);
        inv.inventory().setMenuSlot(36,paper);
        ticks(use,duration);
        require(paper.equals(inv.held())&&stats.takeDirty().isEmpty(),"changed item does not count");

        inv.inventory().setMenuSlot(36,apples);
        sounds.clear();
        start(use);
        ticks(use,duration-1);
        require(apples.equals(inv.held())&&stats.takeDirty().isEmpty()&&vitals.status().food()==8,"before completion no use");
        int before=sounds.size();
        use.tick();
        require(sounds.size()==before+1&&sounds.getLast().equals(new SoundState(0,8,2)),
                "completion sound is still emitted before the stat, food and inventory changes");
        require(inv.held().count()==1&&inv.held().item()==apples.item()&&vitals.status().food()==12,"ordinary apple completion");
        require(stats.takeDirty().equals(List.of(new PlayerStatistics.Count(USED,APPLE,1))),"one used statistic");
        require(stats.takeScored().equals(List.of(new PlayerStatistics.ScoreChange(
                StatisticRegistry.name(USED,APPLE),Optional.of(1)))),"one scoring impulse");
        ticks(use,duration);
        use.close();
        require(stats.value(USED,APPLE)==1&&stats.takeDirty().isEmpty()&&stats.takeScored().isEmpty(),"no repeat award");
        System.out.println("Live consumable statistics: one completion in native effect order; interrupted, stale and non-consumable zero.");
    }

    private static void start(PlayItemUseIngress use)throws Exception {
        use.receive(PlayItemUsePackets.write(new PlayItemUsePackets.Use(0,0,0,0)),null,ignored->{},ignored->true);
    }
    private static void ticks(PlayItemUseIngress use,int count){for(int i=0;i<count;i++)use.tick();}
    private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
