package calcite.runtime;

import calcite.game.MobEffects;
import calcite.wire.CommandTreePacket;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMobEffectPackets;
import calcite.wire.PlayRespawnPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.world.BlockPos;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import static calcite.runtime.PlayDimensionTransition.*;

public final class StockRealmContentTest {
    public static void main(String[] args)throws Exception {
        String from="minecraft:overworld",to="minecraft:the_nether";
        var owner=new StockPlayInventoryOwner(null,3,()->true);
        var menu=owner.ingress();
        menu.attach();
        int initialState=owner.initialContent().state();
        var stale=new PlayLevelInfoPackets.Content(0,initialState,
                Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty());
        var target=new Level(new PlayLevelInfoPackets.Border(0,0,6000,6000,0,29999984,5,15),
                new PlayLevelInfoPackets.Time(140,List.of()),new PlayLevelInfoPackets.Spawn(
                new PlayJoinPackets.GlobalPos(from,new BlockPos(3,65,-4)),0,0),Optional.empty(),
                new PlayLevelInfoPackets.TickingState(20,false),0);
        var commandTree=new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,
                false,List.of(),OptionalInt.empty())),0);
        var hunger=new MobEffects.Active(MobEffects.Kind.HUNGER,new MobEffects.Details(50,1,false,true,false),
                List.of(new MobEffects.Details(240,0,false,true,false)));
        var resist=new MobEffects.Active(MobEffects.Kind.RESISTANCE,new MobEffects.Details(-1,0,true,false,true),List.of());
        var vitals=new StockPlayVitals(new NbtCodec.CompoundTag(Map.of(
                "active_effects",new NbtCodec.ListTag(10,List.of(hunger.saved(),resist.saved())))));
        var liveEffects=vitals.effects();
        var before=liveEffects.chain().effects();
        var view=new View(commandTree,List.of(),target,stale,liveEffects.transferEffects(),List.of("minecraft:desaturate"));
        var traveller=new Player(21,PlayJoinPackets.GameMode.SURVIVAL,Optional.empty(),Optional.empty(),0,0,
                PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.SURVIVAL),3);
        var dims=List.of(new JoinWirePrefix.Dimension(from,0,63,PlayJoinPackets.Difficulty.NORMAL,false,false),
                new JoinWirePrefix.Dimension(to,1,32,PlayJoinPackets.Difficulty.NORMAL,false,false));
        var plan=ordinary(dims,from,to,false,traveller,new Teleport(1,-16.5,68,32.5,0,0),view);

        var patched=new ScalarItemStacks.Stack(StockItemData.id("minecraft:stone_pickaxe"),1,
                List.of(new ScalarItemStacks.Change(ScalarItemStacks.Component.DAMAGE,new ScalarItemStacks.NumberValue(3))));
        owner.inventory().setMenuSlot(39,patched);
        var revised=plan.packetsWithLiveContent(menu.cleanRealmContent());
        var original=plan.packets();
        check(original.size()==revised.size(),"stock transfer must not append a second repair");
        check(PlayRespawnPackets.readRespawn(revised.getFirst()).spawn().dimension().equals(to),"target realm stays pinned");
        int content=-1;
        for(int i=0;i<revised.size();i++){
            if(name(revised.get(i)).equals("container_set_content")){
                check(content==-1,"exactly one inventory frame");
                content=i;
            } else check(Arrays.equals(original.get(i),revised.get(i)),"unrelated transition frame "+i+" changed");
        }
        check(content>0&&name(revised.get(content-1)).equals("ticking_step")
                &&name(revised.get(content+1)).equals("set_held_slot")
                &&name(revised.get(content+2)).equals("update_mob_effect"),"inventory precedes held slot and effects");
        var first=PlayMobEffectPackets.readUpdate(revised.get(content+2));
        var second=PlayMobEffectPackets.readUpdate(revised.get(content+3));
        check(first.equals(new PlayMobEffectPackets.Update(21,MobEffects.Kind.HUNGER.id(),1,50,2))
                &&second.equals(new PlayMobEffectPackets.Update(21,MobEffects.Kind.RESISTANCE.id(),0,-1,5)),
                "active list order, current duration and flags; no hidden effect or blend");
        check(PlayLevelInfoPackets.readPostEffects(revised.get(content+4)).equals(List.of("minecraft:desaturate"))
                &&revised.size()==content+5,"active effects end immediately before post effects");
        check(before.equals(liveEffects.chain().effects())&&before.getFirst().hidden().size()==1,
                "departure did not tick, change or discard the hidden effect");
        var codec=ScalarItemStacks.builtin().stockMapCodec();
        var restored=PlayContainerPackets.readContent(revised.get(content),codec);
        check(restored.container()==0&&restored.slots().size()==46&&restored.state()==((initialState+1)&32767)
                &&restored.cursor()==null&&patched.equals(restored.slots().get(39)),"live stock and native state advance");
        check(restored.state()==owner.initialContent().state(),"same authoritative menu advanced");
        var wouldRepair=new ArrayList<byte[]>();
        menu.broadcast(wouldRepair::add);
        check(wouldRepair.isEmpty(),"the live content already forced the remote slot snapshot");
        owner.inventory().setMenuSlot(1,patched);
        denied(menu::cleanRealmContent);
        check(owner.initialContent().state()==restored.state(),"dirty grid did not advance the menu");
        denied(()->plan.packetsWithLiveContent(revised.getFirst()));
        System.out.println("stock realm content: one live component-aware frame at the native boundary");
    }

    private static String name(byte[] body)throws ProtocolException {
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    @FunctionalInterface private interface Checked {void run()throws ProtocolException;}
    private static void denied(Checked test)throws ProtocolException{
        try{test.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("expected refusal");
    }
}
