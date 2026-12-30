package calcite.runtime;

import calcite.game.*;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;

public final class StockConsumptionOwnerNativeTest {
    private static final int EATER=17;
    private static final String DIM="minecraft:overworld";
    private static final Vec3 AT=new Vec3(-13.125,63.75,4.375);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final String[] FOODS={"apple","rotten_flesh","chicken","spider_eye","pufferfish","golden_apple","enchanted_golden_apple","honey_bottle","milk_bucket","potion"};
    private static CompoundTag initial(){
        return new CompoundTag(Map.of("foodLevel",new IntTag(8),"foodSaturationLevel",new FloatTag(1),
                "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
    }
    private static Stack stack(String name){
        return new Stack(StockItemData.id("minecraft:"+name),name.equals("honey_bottle")||name.equals("milk_bucket")||name.equals("potion")?1:2,
                name.equals("potion")?List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:water_breathing",List.of()))):List.of());
    }
    public static void main(String[] args)throws Exception{
        List<String> ref;
        try(var in=Objects.requireNonNull(StockConsumptionOwnerNativeTest.class.getResourceAsStream("stock-consumption-owner-native.tsv"))){
            ref=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path dir=Files.createTempDirectory("stock-consume-native");
        int physical=0,sounds=0,finalEvents=0;
        try{
            for(int i=0;i<FOODS.length;i++){
                String name=FOODS[i];var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                for(long seed:new long[]{0,1,22,333,1000,-1,987654321,31415}){
                    var saved=initial();
                    var inv=new StockPlayInventoryOwner(saved,0,()->true);inv.inventory().setMenuSlot(36,stack(name));
                    var vitals=new StockPlayVitals(saved);var selfPackets=new ArrayList<byte[]>();
                    var w=new LiveStockItemUseWorld(inv,vitals,EATER,selfPackets::add);
                    var rng=new Random(seed);var publications=new LiveBlockPublications();
                    var requests=new ArrayList<LiveStockItemUseWorld.SoundRequest>();
                    w.bindConsumptionOwner(()->rng,request->{requests.add(request);publications.stockConsumeSound(DIM,AT,request);});
                    if(name.equals("honey_bottle")||name.equals("milk_bucket"))
                        w.effects().add(new MobEffects.Active(MobEffects.Kind.POISON,90,0),null,w.effectState());
                    var use=new PlayerItemUse<Stack>(w);
                    var plan=w.consumable(inv.held());check(plan!=null,"stock admitted "+name);
                    check(use.start(Hand.MAIN)==PlayerItemUse.Result.STARTED,"actual held use "+name);
                    for(int tick=1;tick<=plan.ticks();tick++)
                        check(use.tick()==(tick==plan.ticks()?PlayerItemUse.Result.CONSUMED:PlayerItemUse.Result.TICKING),"actual completion "+name+"/"+tick);
                    int event=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"entity_event");
                    int completion=0;
                    for(var p:selfPackets){
                        int id=new PacketReader(p).varInt();
                        if(id==event&&PlayJoinBootstrap.readEntityEvent(p).event()==9){completion++;check(PlayJoinBootstrap.readEntityEvent(p).entityId()==EATER,"completion recipient");}
                        check(!Set.of("sound","sound_entity").contains(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,id)),"self got a fake consumption sound");
                    }
                    check(completion==1,"one native self completion event");finalEvents++;
                    var actual=publications.drain();
                    check(actual.size()==requests.size(),"real level queue has every request");
                    var other=LiveBlockPublications.packetsFor(actual,99,(d,c,l)->false,(d,p,r)->d.equals(DIM)&&r>=1);
                    var eater=LiveBlockPublications.packetsFor(actual,EATER,(d,c,l)->false,(d,p,r)->d.equals(DIM)&&r>=1);
                    var outside=LiveBlockPublications.packetsFor(actual,99,(d,c,l)->false,(d,p,r)->false);
                    check(other.size()==actual.size()&&outside.isEmpty()&&eater.size()==requests.stream().filter(x->x.except()!=EATER).count(),"actual level sound audience");
                    out.writeInt(actual.size());sounds+=actual.size();
                    for(int k=0;k<actual.size();k++){
                        var request=requests.get(k);var row=actual.get(k);var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(row.body());
                        var at=request.blockCenter()?new Vec3(Math.floor(AT.x())+.5,Math.floor(AT.y())+.5,Math.floor(AT.z())+.5):AT;
                        check(sound.position().equals(PlaySoundPackets.Position.fromBlocks(at.x(),at.y(),at.z()))&&row.effect().equals(at)&&row.except()==request.except(),"actual positional sound");
                        var holder=request.sound().direct()?new PlaySoundPackets.Direct(request.sound().name(),Optional.ofNullable(request.sound().range())):
                                new PlaySoundPackets.Registered(ITEMS.stockSoundId(request.sound().name()));
                        check(sound.holder().equals(holder)&&sound.source()==PlaySoundPackets.Source.PLAYERS,"actual native sound holder");
                        outString(out,request.sound().name());out.writeInt(request.sound().direct()?1:0);out.writeFloat(sound.volume());out.writeFloat(sound.pitch());
                        out.writeInt(request.blockCenter()?1:0);out.writeInt(row.except());out.writeLong(sound.seed());
                    }
                    out.writeInt(vitals.status().food());out.writeFloat(vitals.status().saturation());
                    var effects=vitals.effects().chain().effects();out.writeInt(effects.size());
                    for(var e:effects){out.writeInt(e.kind().id());out.writeInt(e.now().duration());out.writeInt(e.now().amplifier());}
                    out.writeInt(rng.nextInt());
                    var left=inv.held();
                    String wanted=switch(name){case "milk_bucket"->"bucket";case "potion","honey_bottle"->"glass_bottle";default->name;};
                    check(left!=null&&left.count()==1&&StockItemData.name(left.item()).equals("minecraft:"+wanted),"actual consumption remainder "+name);
                    if(seed==333){
                        var snapshot=StockPlayVitals.merge(saved,vitals.snapshot());
                        var data=StockPlayerSlots.write(snapshot,inv.inventory(),0);
                        var player=new UUID(251,i+1);var files=new PlayerSaveFiles(dir,Clock.systemUTC());files.save(player,data);
                        var cold=new PlayerSaveFiles(dir,Clock.systemUTC()).load(player).orElseThrow().data();
                        var playerInv=new StockPlayInventoryOwner(cold,0,()->true);var playerVitals=new StockPlayVitals(cold);
                        new LiveStockItemUseWorld(playerInv,playerVitals,EATER,ignored->{});
                        check(playerInv.inventory().snapshot(0).equals(inv.inventory().snapshot(0))&&
                                playerVitals.status().food()==vitals.status().food()&&
                                playerVitals.status().saturation()==vitals.status().saturation()&&
                                playerVitals.effects().chain().effects().equals(effects),"physical cold consumed stack and effects");
                        physical++;
                    }
                }
                String actual=name+"\t8\t"+bytes.size()+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
                check(actual.equals(ref.get(i)),"native consume actual "+actual+" expected "+ref.get(i));
            }
            var inv=new StockPlayInventoryOwner(new CompoundTag(Map.of("foodLevel",new IntTag(20))),0,()->true);
            var full=new LiveStockItemUseWorld(inv,new StockPlayVitals(new CompoundTag(Map.of("foodLevel",new IntTag(20)))),EATER,ignored->{});
            inv.inventory().setMenuSlot(36,stack("apple"));
            full.bindConsumptionOwner(()->{throw new AssertionError("refused full food drew");},r->{throw new AssertionError("refused full food published");});
            check(new PlayerItemUse<Stack>(full).start(Hand.MAIN)==PlayerItemUse.Result.REJECTED,"full food refusal");
            check(full.consumable(stack("ominous_bottle"))==null,"unadmitted omen unchanged");
            System.out.println("80 native stock consumptions, "+sounds+" real level positional sounds, "+finalEvents+" self completion events, "+physical+" physical cold players");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void outString(DataOutputStream out,String name)throws IOException{
        byte[] bytes=name.getBytes(StandardCharsets.UTF_8);check(bytes.length<128,"stock name bound");out.writeByte(bytes.length);out.write(bytes);
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
