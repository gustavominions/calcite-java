package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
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

/** Current admitted direct-combat owner, real held inventory/vitals/stats and cold player saves. */
public final class StockPlayerMeleeReceiptTest {
    private static final int ACTOR=17,TARGET=31;
    private static final UUID ONE=new UUID(63,889),TWO=new UUID(63,890);
    private static final Vec3 AT=new Vec3(7.25,80.5,8.125),TO=new Vec3(9,80.5,8.25),ZERO=new Vec3(0,0,0);
    private static final int SHARP=StockEnchantmentRegistry.builtin().index("minecraft:sharpness");
    private static final CompoundTag SAVED=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
    private record Profile(int shape,long seed,String name,int sharp,int damage,boolean creative,boolean immune,
                           boolean ground,int ticks,boolean denied,float yaw,float absorption,float exhaustion){}
    private static Profile profile(int shape,long seed){
        String name=shape==0?"air":shape==6?"iron_axe":shape==4||shape==5||shape==8?"diamond_sword":"iron_sword";
        return new Profile(shape,seed,name,shape==4?3:shape==5?5:0,shape==7?249:0,shape==8,shape==9,
                shape!=2&&shape!=4,shape==0?0:shape==3?1:30,shape==12||shape==13,seed==0?0F:seed==333?83.25F:-179.9F,
                shape==10?20F:shape==15?2F:0F,shape==14?39.95F:0F);
    }
    private static Stack item(Profile p){
        if(p.name.equals("air"))return null;
        var patches=new ArrayList<Change>();
        if(p.damage>0)patches.add(new Change(Component.DAMAGE,new NumberValue(p.damage)));
        if(p.sharp>0)patches.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(SHARP,p.sharp)));
        return new Stack(StockItemData.id("minecraft:"+p.name),1,patches);
    }
    private static Snapshot motion(Vec3 at,Mode mode,boolean ground,float yaw){
        var physics=new Physics(at,ZERO,ground,false,false,false,null,false);
        return new Snapshot(physics,new Angles(yaw,0),new AuthoritativeMovement.Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),
                at,at,ZERO,0,0,0,false,0,true,false);
    }
    private static void check(boolean x,String label){if(!x)throw new AssertionError(label);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void write(DataOutputStream out,int type,byte[] body)throws IOException{out.writeInt(type);out.writeInt(body.length);out.write(body);}
    private static void output(DataOutputStream out,int type,byte[] body){try{write(out,type,body);}catch(IOException e){throw new UncheckedIOException(e);}}
    private static void swing(DataOutputStream out,PlayerAttack.Swing s,boolean accepted)throws IOException{
        out.writeInt(1);out.writeFloat(s.damage());out.writeFloat(s.strength());out.writeFloat(s.baseDamage());out.writeFloat(s.magicDamage());
        out.writeInt(s.critical()?1:0);out.writeInt(s.sweep()?1:0);out.writeInt(accepted?1:0);
    }
    private static final class Actor implements LivePlayerCombat.Fighter {
        final Profile p;final Snapshot m;final StockPlayInventoryOwner inv;final StockPlayVitals vitals;
        final PlayerStatistics stats=new PlayerStatistics(false);final StockLevelRandom random,drawn;
        final java.util.function.LongSupplier soundSeed=LiveBlockPublications.soundSeeds();
        final boolean source;final DataOutputStream out;
        boolean handled;int done,contacts;float incoming;
        Actor(Profile p,boolean source,DataOutputStream out)throws Exception{
            this.p=p;this.source=source;this.out=out;
            Mode mode=(source?p.creative:p.immune)?Mode.CREATIVE:Mode.SURVIVAL;
            m=StockPlayerMeleeReceiptTest.motion(source?AT:p.shape==13?new Vec3(40,80.5,8.25):TO,mode,source?p.ground:true,source?p.yaw:0);
            var fields=new HashMap<String,Tag>(SAVED.children());
            fields.put("Health",new FloatTag(20));
            fields.put("AbsorptionAmount",new FloatTag(source?0:p.absorption));
            fields.put("foodExhaustionLevel",new FloatTag(source?p.exhaustion:0));
            var saved=new CompoundTag(fields);
            inv=new StockPlayInventoryOwner(saved,0,()->true);inv.ingress().attach();inv.withMode(()->mode);inv.bindStatistics(stats);
            random=new StockLevelRandom(p.seed);drawn=new StockLevelRandom(p.seed+1);
            inv.bindDamageRandom(()->random);
            if(source)inv.inventory().setMenuSlot(36,item(p));
            vitals=new StockPlayVitals(saved,new LivePlayerEnvironment.Rules(true,true,true),()->mode);
        }
        public int entity(){return source?ACTOR:TARGET;}
        public Snapshot motion(){return m;}
        public boolean alive(){return vitals.health()>0;}
        public float health(){return vitals.health();}
        public boolean mayHarm(LivePlayerCombat.Fighter target){return source&&target.entity()==TARGET&&p.shape!=12;}
        public LivePlayerCombat.Attributes attackAttributes(){
            var gear=inv.equipment();var held=inv.held();
            double speed=StockEquipmentSlots.attribute(gear,"minecraft:attack_speed",4);
            float base=(float)StockEquipmentSlots.attribute(gear,"minecraft:attack_damage",1);
            var c=new PlayerAttack.Conditions(true,p.ground,p.ground?0:3,false,false,false,false,false,StockEquipmentSlots.sword(held),0,
                    StockEquipmentSlots.attribute(gear,"minecraft:movement_speed",.1));
            return new LivePlayerCombat.Attributes(speed,base,LiveCombatEnchantments.meleeBonus(held,"minecraft:player"),0,
                    StockEquipmentSlots.attackRange(gear,held,p.creative),c,
                    m.profile().body().pose().eyeHeight(m.profile().body().scale()));
        }
        public PlayerHurt.Result hurt(float damage){incoming=damage;return vitals.hit(damage,inv,true);}
        public void damaged(LivePlayerCombat.Fighter attacker,PlayerAttack.Swing s,PlayerHurt.Result result){contacts++;}
        private StockPlayerMeleeReceipt receipt(DataOutputStream effects){
            return new StockPlayerMeleeReceipt(inv,vitals,soundSeed,entity(),m,new StockPlayerMeleeReceipt.Output(){
                public void sound(byte[] body){output(effects,1,body);}
                public void visible(byte[] body){output(effects,2,body);}
                public void particle(PlayParticlePackets.Update body){try{write(effects,3,body.encode());}catch(IOException e){throw new UncheckedIOException(e);}}
                public void worn(){output(effects,5,new byte[0]);}
            });
        }
        @Override public void missed(LivePlayerCombat.Fighter target,PlayerAttack.Swing s)throws IOException{
            handled=true;swing(out,s,false);
            var bytes=new ByteArrayOutputStream();var effects=new DataOutputStream(bytes);
            receipt(effects).missed();out.writeInt(bytes.size());out.write(bytes.toByteArray());
        }
        @Override public void swung(LivePlayerCombat.Fighter target,PlayerAttack.Swing s,float dealt)throws IOException{
            handled=true;done++;swing(out,s,true);
            var bytes=new ByteArrayOutputStream();var effects=new DataOutputStream(bytes);
            var pos=target.motion().position();var body=target.motion().profile().body();
            var middle=new Vec3(pos.x(),pos.y()+(double)body.pose().height(body.scale())*.5,pos.z());
            receipt(effects).complete(inv.held(),s,target.entity(),middle,dealt,()->write(effects,4,new byte[0]));
            out.writeInt(bytes.size());out.write(bytes.toByteArray());
        }
        int damage(){var held=inv.held();return held==null?-1:((NumberValue)ScalarItemStacks.builtin().effective(held,Component.DAMAGE)).value();}
        void cold(PlayerSaveFiles files,PlayerStatisticsFiles statFiles,UUID id)throws Exception{
            var base=StockPlayerSlots.write(SAVED,inv.inventory(),inv.selected());
            var data=StockPlayVitals.merge(base,vitals.snapshot());
            files.save(id,data);statFiles.save(id,stats);
            var raw=files.load(id).orElseThrow().data();
            var i=new StockPlayInventoryOwner(raw,0,()->true);
            var v=new StockPlayVitals(raw);
            eq(inv.inventory().snapshot(0),i.inventory().snapshot(0));
            eq(vitals.health(),v.health());eq(vitals.status().absorption(),v.status().absorption());
            eq(vitals.status().exhaustion(),v.status().exhaustion());
            var loaded=statFiles.load(id,false).orElseThrow();
            for(String name:List.of("minecraft:used","minecraft:broken"))
                eq(stats.value(name,"minecraft:"+p.name),loaded.value(name,"minecraft:"+p.name));
            eq(stats.value("minecraft:custom","minecraft:damage_dealt"),loaded.value("minecraft:custom","minecraft:damage_dealt"));
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> rows;String inspect;
        try(var in=Objects.requireNonNull(StockPlayerMeleeReceiptTest.class.getResourceAsStream("stock-player-melee-native.tsv"))){
            var all=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            rows=all.stream().filter(s->!s.startsWith("inspect")).toList();inspect=all.stream().filter(s->s.startsWith("inspect")).findFirst().orElseThrow().split("\t")[1];
        }
        var temp=Files.createTempDirectory("stock-melee-receipt");int cases=0,hit=0,refused=0,total=0;
        try{
            var files=new PlayerSaveFiles(temp.resolve("players/data"),Clock.systemUTC());var statFiles=new PlayerStatisticsFiles(temp);
            for(int shape=0;shape<16;shape++)for(long seed:new long[]{0,333,-1}){
                var p=profile(shape,seed);
                var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                var source=new Actor(p,true,out);var target=new Actor(p,false,out);
                check(StockPlayerMeleeReceipt.supports(source.inv.held()),"selected ordinary stock");
                var combat=new LivePlayerCombat(source,id->id==TARGET?Optional.of(target):Optional.empty());
                for(int i=0;i<p.ticks;i++)combat.tick();
                for(int turn=0;turn<(shape==11?2:1);turn++){
                    source.handled=false;
                    boolean accepted=combat.interact(new PlayPeerInteraction.Request(PlayPeerInteraction.Kind.ATTACK,TARGET,0,new PackedVelocity.Vec(0,0,0),false));
                    if(!source.handled){check(!accepted&&p.denied,"no source receipt on denied target");out.writeInt(0);refused++;}
                    else if(accepted)hit++;else refused++;
                }
                eq(source.done,target.contacts);
                out.writeFloat(target.health());out.writeFloat(target.vitals.status().absorption());out.writeFloat(source.vitals.status().exhaustion());
                out.writeInt(source.stats.value("minecraft:used","minecraft:"+p.name));
                out.writeInt(source.stats.value("minecraft:broken","minecraft:"+p.name));
                out.writeInt(source.stats.value("minecraft:custom","minecraft:damage_dealt"));
                out.writeInt(source.damage());out.writeInt(source.done);out.writeLong(source.random.nextLong());out.writeLong(source.drawn.nextLong());
                byte[] raw=bytes.toByteArray();
                var line=shape+"\t"+seed+"\t"+raw.length+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
                if(!rows.get(cases).equals(line)){
                    if(shape==4&&seed==333)System.err.println("candidate "+HexFormat.of().formatHex(raw)+" native "+inspect);
                    throw new AssertionError(line+" != "+rows.get(cases));
                }
                source.cold(files,statFiles,ONE);target.cold(files,statFiles,TWO);cases++;total+=raw.length;
            }
            check(!StockPlayerMeleeReceipt.supports(new Stack(StockItemData.id("minecraft:mace"),1,List.of())),"mace remains separate");
            check(!StockPlayerMeleeReceipt.supports(new Stack(StockItemData.id("minecraft:iron_sword"),1,
                    List.of(new Change(Component.ENCHANTMENTS,new StockItemEnchantments.Levels(Map.of(
                            StockEnchantmentRegistry.builtin().index("minecraft:fire_aspect"),1)))))),"unproved post attack effect remains separate");
            System.out.println(cases+" direct stock melee profiles, "+hit+" accepted/"+refused+" refused, "+total+" exact native charged/damage/feedback/stat/RNG bytes, "+(cases*2)+" cold player/stat roots");
        }finally{try(var walk=Files.walk(temp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
