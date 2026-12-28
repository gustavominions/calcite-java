package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AnimalGrowth;
import calcite.game.AuthoritativeMovement;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityPackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayContainerPackets;
import calcite.wire.PlaySoundPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.PlayJoinBootstrap;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentDeathLifecycleTest {
    private static final Vec3 POSITION=new Vec3(.5,64,.5);
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final UUID CORPSE=new UUID(3,7), EFFECT=new UUID(3,8);

    public static void main(String[] args)throws Exception {
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var directory=Files.createTempDirectory("calcite-resident-death");
        try {
            var store=new ItemEntityAnvil(directory);
            var corpse=row(CORPSE,false);
            var effect=row(EFFECT,true);
            store.initializeIfAbsent(COLUMN,List.of(corpse,effect),1,()->{});
            var before=owner(store);
            before.activate(COLUMN);
            equal(before.mobViews().size(),1);
            equal(before.mobViews().getFirst().health(),0F);
            equal(before.mobTarget(before.mobViews().getFirst().entity()).isEmpty(),true);
            before.tick(List.of(),1,2);
            before.flush(2,()->{});
            equal(field(store,CORPSE,"DeathTime"),new IntTag(18));
            before.tick(List.of(COLUMN),2,2);
            before.flush(3,()->{});
            equal(field(store,CORPSE,"DeathTime"),new ShortTag((short)19));
            equal(before.mobDeaths(),List.of());

            var reopened=owner(store);
            reopened.activate(COLUMN);
            var first=new LiveResidentMobTracker(registry);
            var second=new LiveResidentMobTracker(registry);
            var newcomer=new LiveResidentMobTracker(registry);
            int entity=reopened.mobViews().getFirst().entity();
            equal(first.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true).size(),2);
            equal(second.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true).size(),2);
            reopened.tick(List.of(COLUMN),3,2);
            reopened.flush(4,()->{});
            equal(reopened.mobViews(),List.of());
            equal(reopened.views(),List.of());
            equal(reopened.orbViews(),List.of());
            equal(store.read(COLUMN).entities(),List.of(effect));
            for(var watcher:List.of(first,second)){
                var packets=watcher.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true);
                equal(packets.size(),2);
                equal(PlayJoinBootstrap.readEntityEvent(packets.getFirst()),new PlayJoinBootstrap.EntityEvent(entity,(byte)60));
                equal(PlayEntityPackets.read(packets.getLast()),new PlayEntityPackets.Remove(List.of(entity)));
                equal(watcher.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true),List.of());
            }
            equal(newcomer.refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true),List.of());
            checkDestroyedScoreHolders(Files.createDirectory(directory.resolve("destroyed-scores")));
            checkNoAi(Files.createDirectory(directory.resolve("no-ai")),registry);
            checkSnowballStep(Files.createDirectory(directory.resolve("snowball")));
            checkNoGravity(Files.createDirectory(directory.resolve("no-gravity")),registry);
            checkInvulnerability(Files.createDirectory(directory.resolve("invulnerability")));
            checkNameTag(Files.createDirectory(directory.resolve("name-tag")),registry);
            checkFeeding(Files.createDirectory(directory.resolve("feeding")));
            checkAgeLock(Files.createDirectory(directory.resolve("age-lock")));
            checkBodyDimensions(Files.createDirectory(directory.resolve("body-dimensions")),registry);
            checkVisualFire(Files.createDirectory(directory.resolve("visual-fire")),registry);
            checkJockeyDespawn(Files.createDirectory(directory.resolve("jockey-despawn")));
            checkBreedingPartner(Files.createDirectory(directory.resolve("breeding-partner")));
            checkAnimalIdleRoll(Files.createDirectory(directory.resolve("animal-idle-roll")));
        } finally {
            try(var paths=Files.walk(directory)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);
            }
        }
        System.out.println("Saved resident death: frozen tick, 18→19 on disk, reopen, then event 60 and remove for paired viewers");
    }

    private static void checkNoAi(Path directory,PinnedVanillaRegistrySnapshot registry)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var chicken=new UUID(14,3);
        var cow=new UUID(14,4);
        var fields=new LinkedHashMap<String,Tag>(row(chicken,false).children());
        fields.put("id",new StringTag("minecraft:chicken"));
        fields.put("Health",new FloatTag(4));
        fields.remove("DeathTime");
        fields.put("Motion",new ListTag(6,List.of(new DoubleTag(.125),new DoubleTag(-.25),new DoubleTag(.002))));
        fields.put("NoAI",new IntTag(1));
        fields.put("LeftHanded",new ByteTag((byte)1));
        var name=new StringTag("Shy λ");
        fields.put("CustomName",new CompoundTag(java.util.Map.of("text",name)));
        fields.put("CustomNameVisible",new IntTag(1));
        fields.put("Silent",new ShortTag((short)1));
        fields.put("Glowing",new LongTag(1));
        fields.put("HurtTime",new IntTag(2));
        fields.put("EggLayTime",new IntTag(1));
        var suffix=new StringTag(" Bell");
        var styled=new CompoundTag(Map.of("text",new StringTag("Daisy"),"color",new StringTag("gold"),
                "bold",new IntTag(1),"extra",new ListTag(10,List.of(new CompoundTag(Map.of("text",suffix))))));
        var canonical=new CompoundTag(Map.of("text",new StringTag("Daisy"),"color",new StringTag("gold"),
                "bold",new ByteTag((byte)1),"extra",new ListTag(8,List.of(suffix))));
        var styledField=new PlayEntityMetadata.Field(2,new PlayEntityMetadata.OptionalComponent(Optional.of(canonical)));
        var second=namedRow(cow,4.5,styled);
        var hovering=new UUID(14,5);
        var interactive=new CompoundTag(Map.of("text",new StringTag("Note"),"hover_event",new CompoundTag(
                Map.of("action",new StringTag("show_text"),"value",new StringTag("Hidden note")))));
        var dynamic=new UUID(14,6);
        var selector=new CompoundTag(Map.of("selector",new StringTag("@s")));
        store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(fields),second,namedRow(hovering,6.5,interactive),
                namedRow(dynamic,7.5,selector)),1,()->{});
        var owner=owner(store);
        owner.activate(COLUMN);
        var tracker=new LiveResidentMobTracker(registry);
        var seen=tracker.refresh(owner.mobViews(),owner.mobDeaths(),POSITION,c->true);
        var metadata=PlayEntityMetadata.read(seen.get(1));
        equal(metadata.fields().contains(new PlayEntityMetadata.Field(15,new PlayEntityMetadata.Tiny((byte)3))),true);
        equal(metadata.fields().subList(0,4),List.of(
                new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)64)),
                new PlayEntityMetadata.Field(2,new PlayEntityMetadata.OptionalComponent(java.util.Optional.of(name))),
                new PlayEntityMetadata.Field(3,new PlayEntityMetadata.Flag(true)),
                new PlayEntityMetadata.Field(4,new PlayEntityMetadata.Flag(true))));
        equal(PlayEntityMetadata.read(seen.get(3)).fields().contains(styledField),true);
        equal(PlayEntityMetadata.read(seen.get(5)).fields().stream().anyMatch(f->f.slot()==2),false);
        equal(PlayEntityMetadata.read(seen.get(7)).fields().stream().anyMatch(f->f.slot()==2),false);
        owner.tick(List.of(),1,2);
        owner.flush(2,()->{});
        equal(field(store,chicken,"HurtTime"),new IntTag(2));
        equal(owner.views(),List.of());
        owner.tick(List.of(COLUMN),2,2);
        owner.flush(3,()->{});
        var body=owner.mobViews().getFirst();
        equal(body.position(),POSITION);
        equal(body.velocity(),new Vec3(.125,-.15,0));
        equal(field(store,chicken,"NoAI"),new ByteTag((byte)1));
        equal(field(store,chicken,"HurtTime"),new ShortTag((short)1));
        equal(field(store,chicken,"CustomName"),name);
        for(var flag:List.of("CustomNameVisible","Silent","Glowing"))equal(field(store,chicken,flag),new ByteTag((byte)1));
        equal(field(store,cow,"CustomName"),canonical);
        equal(field(store,hovering,"CustomName"),interactive);
        equal(field(store,dynamic,"CustomName"),selector);
        equal(body.eggSound(),null);
        equal(owner.views().getFirst().stack().item(),StockItemData.id("minecraft:egg"));
        equal(owner.views().size(),1);
        var reopened=owner(store);
        reopened.activate(COLUMN);
        equal(reopened.mobViews().getFirst().flags(),(byte)3);
        equal(reopened.mobViews().getFirst().position(),POSITION);
        var after=new LiveResidentMobTracker(registry).refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true);
        equal(PlayEntityMetadata.read(after.get(3)).fields().contains(styledField),true);
    }

    private static CompoundTag namedRow(UUID id,double x,Tag name)throws Exception {
        var fields=new LinkedHashMap<String,Tag>(protectedMob(id,"minecraft:cow",x,false,0).children());
        fields.put("CustomName",name);
        return new CompoundTag(fields);
    }

    private static void checkAnimalIdleRoll(Path directory)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var ordinary=new UUID(348,1);var noAi=new UUID(348,2);var persistent=new UUID(348,3);
        var rows=new ArrayList<CompoundTag>();
        for(var row:List.of(chicken(ordinary,4.5,false,false,false,null),
                chicken(noAi,6.5,false,true,false,null),chicken(persistent,8.5,false,false,true,null))){
            var fields=new LinkedHashMap<String,Tag>(row.children());
            fields.put("EggLayTime",new IntTag(602));
            rows.add(new CompoundTag(fields));
        }
        store.initializeIfAbsent(COLUMN,rows,1,()->{});
        var ids=new AtomicInteger();
        var residents=new LiveItemEntities(new Air(){
            @Override public LiveItemEntities.Move move(Vec3 at,Vec3 motion){
                return new LiveItemEntities.Move(at,new Vec3(0,0,0),true);
            }
        },store,ids::incrementAndGet,()->new UUID(21,ids.get()));
        residents.activate(COLUMN);
        for(int tick=1;tick<=601;tick++){
            trackPlayer(residents,64.5);
            residents.tick(List.of(COLUMN),tick,2);
        }
        residents.flush(601,()->{});
        for(var id:List.of(ordinary,noAi,persistent))equal(field(store,id,"EggLayTime"),new IntTag(1));
        trackPlayer(residents,64.5);
        residents.tick(List.of(),602,2);
        equal(residents.views(),List.of());
        trackPlayer(residents,64.5);
        residents.tick(List.of(COLUMN),603,2);
        equal(residents.mobViews().size(),3); // a zero idle roll never removes an ordinary chicken
        equal(residents.mobDeaths(),List.of());
        equal(residents.views().stream().map(egg->egg.stack().item()).toList(),
                java.util.Collections.nCopies(3,StockItemData.id("minecraft:egg")));
        residents.flush(603,()->{});
        // This seed's constructor delay, optional idle roll, and two pitch draws give these resets.
        equal(field(store,ordinary,"EggLayTime"),new IntTag(6214));
        equal(field(store,noAi,"EggLayTime"),new IntTag(6475));
        equal(field(store,persistent,"EggLayTime"),new IntTag(6475));
    }

    private static void checkBreedingPartner(Path directory)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var parent=new UUID(19,1);var original=new UUID(19,2);var replacement=new UUID(19,3);
        store.initializeIfAbsent(COLUMN,List.of(breedingCow(parent,4.5,false),breedingCow(original,5.5,false),
                breedingCow(replacement,1.5,true)),1,()->{});
        class Pasture extends Air {
            double partnerY=64;
            boolean approach;
            int calfMoves;
            @Override public boolean mobDrops(){return false;}
            @Override public LiveItemEntities.Move moveBody(Vec3 at,Vec3 motion,double width,double height){
                if(width==.45f&&height==.7f)calfMoves++;
                return move(at,motion);
            }
            @Override public LiveItemEntities.Move move(Vec3 at,Vec3 motion){
                var placed=at;
                if(at.x()==5.5)placed=new Vec3(at.x(),partnerY,at.z());
                if(at.x()==4.5&&approach)placed=new Vec3(4.25,at.y(),at.z());
                return new LiveItemEntities.Move(placed,new Vec3(0,0,0),true);
            }
        }
        var world=new Pasture();var ids=new AtomicInteger();
        var residents=new LiveItemEntities(world,store,ids::incrementAndGet,()->new UUID(20,ids.get()));
        residents.activate(COLUMN);
        residents.tick(List.of(COLUMN),1,2);
        equal(residents.mobViews().getFirst().yaw(),-90F);
        world.partnerY=70;
        for(int tick=2;tick<=7;tick++)residents.tick(List.of(COLUMN),tick,2);
        equal(residents.mobViews().getFirst().yaw(),-90F); // the nearer cow does not replace a held mate
        world.partnerY=82;
        for(int tick=8;tick<=119;tick++)residents.tick(List.of(COLUMN),tick,2);
        // A held partner beyond the acquisition range remains the target until timeout.
        if(Math.abs(residents.mobViews().getFirst().headYaw()+90F)>0.0001F)
            throw new AssertionError("held partner was dropped before its goal timeout");
        for(int tick=120;tick<=180;tick++)residents.tick(List.of(COLUMN),tick,2);
        // BreedGoal looks at the replacement; this air-only fixture has no navigation path,
        // so the body's last movement yaw stays unchanged while its head turns west.
        var redirected=residents.mobViews().getFirst();
        equal(redirected.yaw(),-90F);
        if(Math.abs(redirected.headYaw()-90F)>0.0001F)
            throw new AssertionError("replacement partner head target: "+redirected.headYaw());
        equal(residents.mobViews().size(),3); // exactly 3 blocks away is not close enough
        world.approach=true;
        int born=180;
        while(born<186&&residents.mobViews().size()==3)residents.tick(List.of(COLUMN),++born,2);
        equal(residents.mobViews().size(),4);
        var calf=residents.mobViews().getLast();
        equal(calf.baby(),true);
        equal(calf.ground(),false);
        equal(calf.position(),new Vec3(4.25,64,.5));
        equal(calf.velocity(),new Vec3(0,0,0));
        equal(world.calfMoves,0);
        equal(residents.orbViews(),List.of());
        residents.flush(born,()->{});
        equal(field(store,calf.uuid(),"OnGround"),new ByteTag((byte)0));
        equal(field(store,calf.uuid(),"Age"),new IntTag(-24000));
        equal(field(store,parent,"Age"),new IntTag(5999));
        equal(field(store,replacement,"Age"),new IntTag(5999));
        equal(field(store,parent,"InLove"),new IntTag(0));
        equal(field(store,replacement,"InLove"),new IntTag(0));
        equal(field(store,original,"Age"),new IntTag(0));
        equal(((IntTag)field(store,original,"InLove")).value()>0,true);
        residents.tick(List.of(),born+1,2);
        equal(residents.mobViews().getLast().ground(),false);
        equal(world.calfMoves,0);
        residents.tick(List.of(COLUMN),born+2,2);
        equal(residents.mobViews().getLast().ground(),true);
        equal(world.calfMoves,1);
        residents.flush(born+2,()->{});
        equal(field(store,calf.uuid(),"Age"),new IntTag(-23999));
        equal(field(store,calf.uuid(),"OnGround"),new ByteTag((byte)1));
    }

    private static CompoundTag breedingCow(UUID id,double x,boolean noAi)throws Exception {
        var fields=new LinkedHashMap<String,Tag>(protectedMob(id,"minecraft:cow",x,false,0).children());
        if(!noAi)fields.remove("NoAI");
        fields.put("InLove",new IntTag(600));
        return new CompoundTag(fields);
    }

    private static void checkJockeyDespawn(Path directory)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var far=new UUID(17,1);var ordinary=new UUID(17,2);var persistent=new UUID(17,3);var related=new UUID(17,4);
        // After the constructor's egg delay roll, this resident's first nextInt(800) is zero.
        var idle=new UUID(348,5);
        var attached=protectedMob(new UUID(17,6),"minecraft:fox",10.5,false,0);
        store.initializeIfAbsent(COLUMN,List.of(chicken(far,4.5,true,true,false,null),
                chicken(ordinary,6.5,false,true,false,null),chicken(persistent,8.5,true,true,true,null),
                chicken(related,10.5,true,true,false,attached),chicken(idle,14.5,true,false,false,null)),1,()->{});
        var ids=new AtomicInteger();
        var residents=new LiveItemEntities(new Air(){
            @Override public LiveItemEntities.Move move(Vec3 at,Vec3 motion){
                return new LiveItemEntities.Move(at,new Vec3(0,0,0),true);
            }
        },store,ids::incrementAndGet,()->new UUID(18,ids.get()));
        residents.activate(COLUMN);
        trackPlayer(residents,132.5);
        residents.tick(List.of(COLUMN),1,0);
        equal(residents.mobViews().size(),5); // exactly 128 from the first jockey
        trackPlayer(residents,141.5);
        residents.tick(List.of(),2,0);
        equal(residents.mobViews().size(),5);
        trackPlayer(residents,141.5);
        residents.tick(List.of(COLUMN),3,0);
        equal(residents.mobViews().stream().map(LiveResidentMobs.View::uuid).toList(),List.of(ordinary,persistent,related,idle));
        for(int i=0;i<599;i++){
            trackPlayer(residents,64.5);
            residents.tick(List.of(COLUMN),4+i,0);
        }
        equal(residents.mobViews().size(),4); // 601 completed AI ticks; now the next check can draw
        trackPlayer(residents,64.5);
        residents.tick(List.of(COLUMN),603,0);
        equal(residents.mobViews().stream().map(LiveResidentMobs.View::uuid).toList(),List.of(ordinary,persistent,related));
        equal(residents.mobDeaths(),List.of());
        equal(residents.views(),List.of());
        residents.flush(603,()->{});
        equal(store.read(COLUMN).entities().stream().map(row->LiveItemEntities.uuid(row.children().get("UUID"))).toList(),
                List.of(ordinary,persistent,related));
    }

    private static CompoundTag chicken(UUID id,double x,boolean jockey,boolean noAi,boolean persistent,CompoundTag passenger)throws Exception {
        var fields=new LinkedHashMap<String,Tag>(protectedMob(id,"minecraft:chicken",x,false,0).children());
        if(!noAi)fields.remove("NoAI");
        if(jockey)fields.put("IsChickenJockey",new IntTag(1));
        if(persistent)fields.put("PersistenceRequired",new ByteTag((byte)1));
        if(passenger!=null)fields.put("Passengers",new ListTag(10,List.of(passenger)));
        fields.put("EggLayTime",new IntTag(12000));
        return new CompoundTag(fields);
    }

    private static void trackPlayer(LiveItemEntities residents,double x){
        var at=new Vec3(x,64,.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        var snapshot=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,at,at,zero,0,0,0,false,0,true,false);
        residents.followSnowballs(new UUID(17,7),900,snapshot);
    }

    private static void checkVisualFire(Path directory,PinnedVanillaRegistrySnapshot registry)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var pig=new UUID(16,1);var cow=new UUID(16,2);
        var fiery=new LinkedHashMap<String,Tag>(protectedMob(pig,"minecraft:pig",4.5,false,0).children());
        fiery.put("Glowing",new ByteTag((byte)1));
        fiery.put("HasVisualFire",new IntTag(1));
        var plain=new LinkedHashMap<String,Tag>(protectedMob(cow,"minecraft:cow",6.5,false,0).children());
        plain.put("HasVisualFire",new IntTag(256));
        store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(fiery),new CompoundTag(plain)),1,()->{});
        var residents=owner(store);residents.activate(COLUMN);
        var tracker=new LiveResidentMobTracker(registry);
        int entity=residents.mobViews().getFirst().entity();
        var glow=new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)64));
        var glowAndFire=new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)65));
        var initial=tracker.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true);
        equal(PlayEntityMetadata.read(initial.get(1)).fields().getFirst(),glow);
        equal(PlayEntityMetadata.read(initial.get(3)).fields().stream().anyMatch(f->f.slot()==0),false);
        residents.tick(List.of(),2,2);
        equal(tracker.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true),List.of());
        residents.tick(List.of(COLUMN),3,2);
        var changed=tracker.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true);
        equal(changed.size(),1);
        equal(PlayEntityMetadata.read(changed.getFirst()),new PlayEntityMetadata.Update(entity,List.of(glowAndFire)));
        equal(tracker.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true),List.of());
        var late=new LiveResidentMobTracker(registry).refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true);
        equal(PlayEntityMetadata.read(late.get(1)).fields().getFirst(),glowAndFire);
        residents.flush(3,()->{});
        equal(field(store,pig,"HasVisualFire"),new ByteTag((byte)1));
        equal(field(store,cow,"HasVisualFire"),null);
        equal(field(store,pig,"Fire"),null);
        equal(field(store,pig,"Health"),new FloatTag(10));
        var reopened=owner(store);reopened.activate(COLUMN);
        var fresh=new LiveResidentMobTracker(registry).refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true);
        equal(PlayEntityMetadata.read(fresh.get(1)).fields().getFirst(),glow);
    }

    private static void checkBodyDimensions(Path directory,PinnedVanillaRegistrySnapshot registry)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var kinds=List.of("cow","pig","sheep","chicken","blaze","fox");
        var rows=new ArrayList<CompoundTag>();
        for(int i=0;i<kinds.size();i++){
            var fields=new LinkedHashMap<String,Tag>(protectedMob(new UUID(15,i),"minecraft:"+kinds.get(i),2.5+i*2,false,0).children());
            fields.put("Age",new IntTag(i==3?-1:-40));
            rows.add(new CompoundTag(fields));
        }
        store.initializeIfAbsent(COLUMN,rows,1,()->{});
        var residents=owner(store);
        residents.activate(COLUMN);
        var views=residents.mobViews();
        equal(views.size(),5);
        var dimensions=new double[][]{{.45f,.7f},{.45f,.45f},{.45f,.65f},{.3f,.4f},{.6f,1.8f}};
        for(int i=0;i<dimensions.length;i++){
            var body=views.get(i);
            equal(body.baby(),i<4);
            equal(residents.mobTarget(body.entity()).orElseThrow().box(),bodyBox(body.position(),dimensions[i][0],dimensions[i][1]));
        }
        var chick=views.get(3);
        var tracker=new LiveResidentMobTracker(registry);
        var first=tracker.refresh(views,residents.mobDeaths(),POSITION,c->true);
        var baby=new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Flag(true));
        equal(PlayEntityMetadata.read(first.get(7)).fields().contains(baby),true);
        residents.tick(List.of(),2,2);
        equal(residents.mobTarget(chick.entity()).orElseThrow().box(),bodyBox(chick.position(),.3f,.4f));
        residents.tick(List.of(COLUMN),3,2);
        equal(residents.mobTarget(chick.entity()).orElseThrow().box(),bodyBox(chick.position(),.4f,.7f));
        var grown=tracker.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true);
        equal(grown.size(),1);
        equal(PlayEntityMetadata.read(grown.getFirst()).fields().contains(
                new PlayEntityMetadata.Field(16,new PlayEntityMetadata.Flag(false))),true);
        residents.flush(3,()->{});
        equal(field(store,chick.uuid(),"Age"),new IntTag(0));
        equal(store.read(COLUMN).entities().stream().filter(row->new UUID(15,5).equals(
                LiveItemEntities.uuid(row.children().get("UUID")))).findFirst().orElseThrow(),rows.getLast());
        var reopened=owner(store);
        reopened.activate(COLUMN);
        var adult=reopened.mobViews().stream().filter(mob->mob.uuid().equals(chick.uuid())).findFirst().orElseThrow();
        equal(adult.baby(),false);
        equal(reopened.mobTarget(adult.entity()).orElseThrow().box(),bodyBox(chick.position(),.4f,.7f));
    }

    private static Aabb bodyBox(Vec3 feet,double width,double height){
        return new Aabb(feet.x()-width/2,feet.y(),feet.z()-width/2,feet.x()+width/2,feet.y()+height,feet.z()+width/2);
    }

    private static void checkNoGravity(Path directory,PinnedVanillaRegistrySnapshot registry)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var item=new UUID(5,1);var orb=new UUID(5,2);var cow=new UUID(5,3);
        var snowball=new UUID(5,4);var ordinary=new UUID(5,5);
        store.initializeIfAbsent(COLUMN,List.of(
                floating(item,"minecraft:item",POSITION,"minecraft:apple",1),
                floating(orb,"minecraft:experience_orb",new Vec3(.5,68,.5),null,1),
                floating(cow,"minecraft:cow",new Vec3(4.5,72,4.5),null,1),
                floating(snowball,"minecraft:snowball",new Vec3(.5,76,.5),"minecraft:snowball",1),
                floating(ordinary,"minecraft:snowball",new Vec3(8.5,76,.5),"minecraft:snowball",256)),1,()->{});
        var ids=new AtomicInteger();
        var owner=new LiveItemEntities(new Air(),store,ids::incrementAndGet,()->new UUID(6,ids.get()));
        owner.activate(COLUMN);
        var items=new LiveItemTracker(1,64).refresh(owner.views(),POSITION,c->true);
        var orbs=new LiveOrbTracker(1).refresh(owner.orbViews(),owner.orbCollections(),POSITION,c->true);
        var mobs=new LiveResidentMobTracker(registry).refresh(owner.mobViews(),owner.mobDeaths(),POSITION,c->true);
        var balls=new LiveSnowballTracker(1).refresh(owner.snowballViews(),owner.snowballBursts(),POSITION,c->true);
        for(var packets:List.of(items,orbs,mobs,balls))equal(floatingFlag(packets.get(1)),true);
        equal(floatingFlag(balls.get(3)),false);
        owner.tick(List.of(COLUMN),1,2);
        owner.flush(2,()->{});
        for(var id:List.of(item,orb,cow,snowball))equal(field(store,id,"NoGravity"),new ByteTag((byte)1));
        for(int entity:List.of(owner.views().getFirst().entity(),owner.orbViews().getFirst().entity(),
                owner.mobViews().getFirst().entity(),owner.snowballViews().getFirst().entity()))
            equal(owner.entityState(entity).orElseThrow().velocity().y(),0D);
        equal(field(store,orb,"Health"),new ShortTag((short)5));
        equal(field(store,orb,"Count"),new IntTag(1));
        equal(field(store,ordinary,"NoGravity"),null);
        equal(owner.snowballViews().getLast().velocity().y(),-.03D*.99F);
    }

    private static void checkSnowballStep(Path directory)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var ball=new UUID(6,1);var start=new Vec3(.9,64,.5);
        store.initializeIfAbsent(COLUMN,List.of(floating(ball,"minecraft:snowball",start,"minecraft:snowball",0)),1,()->{});
        var world=new RecordingAir();
        var ids=new AtomicInteger();
        var owner=new LiveItemEntities(world,store,ids::incrementAndGet,()->new UUID(7,ids.get()));
        owner.activate(COLUMN);
        owner.tick(List.of(COLUMN),1,2);
        var speed=new Vec3(.2*.99F,-.03*.99F,0);
        var end=new Vec3(start.x()+speed.x(),start.y()+speed.y(),start.z());
        equal(world.start,start);equal(world.end,end);
        equal(owner.snowballViews().getFirst().position(),end);
        equal(owner.snowballViews().getFirst().velocity(),speed);
        owner.tick(List.of(COLUMN),2,2);
        var wet=new Vec3(speed.x()*.8F,(speed.y()-.03)*.8F,0);
        var next=new Vec3(end.x()+wet.x(),end.y()+wet.y(),end.z());
        equal(world.start,end);equal(world.end,next);
        equal(owner.snowballViews().getFirst().position(),next);
        equal(owner.snowballViews().getFirst().velocity(),wet);
    }

    private static void checkInvulnerability(Path directory)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var pig=new UUID(8,1);var protectedBlaze=new UUID(8,2);var blaze=new UUID(8,3);
        store.initializeIfAbsent(COLUMN,List.of(
                protectedMob(pig,"minecraft:pig",4.5,false,2),
                protectedMob(protectedBlaze,"minecraft:blaze",8.5,true,0),
                protectedMob(blaze,"minecraft:blaze",12.5,false,0),
                shot(new UUID(8,4),7),shot(new UUID(8,5),11)),1,()->{});
        var owner=owner(store);
        owner.activate(COLUMN);
        var pigTarget=owner.mobTarget(owner.mobViews().getFirst().entity()).orElseThrow();
        var blazeTarget=owner.mobTarget(owner.mobViews().get(1).entity()).orElseThrow();
        equal(owner.prepareMobStrike(pigTarget,12,POSITION),null);
        equal(owner.prepareMobStrike(blazeTarget,25,POSITION),null);
        equal(owner.views(),List.of());
        equal(owner.orbViews(),List.of());
        owner.tick(List.of(),1,2);
        owner.flush(2,()->{});
        equal(field(store,pig,"invulnerable_time"),new IntTag(2));
        equal(owner.prepareMobStrike(pigTarget,12,POSITION),null);

        owner.tick(List.of(COLUMN),2,2);
        owner.flush(3,()->{});
        equal(field(store,pig,"invulnerable_time"),new IntTag(1));
        equal(field(store,protectedBlaze,"Invulnerable"),new ByteTag((byte)1));
        equal(field(store,protectedBlaze,"Health"),new FloatTag(20));
        equal(field(store,blaze,"Health"),new FloatTag(17));
        equal(owner.snowballViews(),List.of());
        equal(owner.prepareMobStrike(pigTarget,1,POSITION),null);

        var reopened=owner(store);
        reopened.activate(COLUMN);
        var afterReload=reopened.mobTarget(reopened.mobViews().stream().filter(m->m.uuid().equals(pig))
                .findFirst().orElseThrow().entity()).orElseThrow();
        equal(reopened.prepareMobStrike(afterReload,1,POSITION),null);
        reopened.tick(List.of(COLUMN),3,2);
        var strike=reopened.prepareMobStrike(afterReload,1,POSITION);
        if(strike==null)throw new AssertionError("expired protection");
        strike.run();
        reopened.flush(4,()->{});
        equal(field(store,pig,"invulnerable_time"),null);
        equal(field(store,pig,"Health"),new FloatTag(9));
    }

    private static CompoundTag protectedMob(UUID uuid,String kind,double x,boolean permanent,int ticks)throws Exception {
        var fields=new LinkedHashMap<String,Tag>(floating(uuid,kind,new Vec3(x,64,.5),null,0).children());
        fields.put("NoAI",new ByteTag((byte)1));
        if(permanent)fields.put("Invulnerable",new IntTag(1));
        if(ticks>0)fields.put("invulnerable_time",new IntTag(ticks));
        return new CompoundTag(fields);
    }

    private static CompoundTag shot(UUID uuid,double x)throws Exception {
        var fields=new LinkedHashMap<String,Tag>(floating(uuid,"minecraft:snowball",new Vec3(x,64,.5),"minecraft:snowball",1).children());
        fields.put("Motion",new ListTag(6,List.of(new DoubleTag(2),new DoubleTag(0),new DoubleTag(0))));
        return new CompoundTag(fields);
    }

    private static void checkNameTag(Path directory,PinnedVanillaRegistrySnapshot registry)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var pig=new UUID(9,1);
        store.initializeIfAbsent(COLUMN,List.of(protectedMob(pig,"minecraft:pig",4.5,false,0)),1,()->{});
        var residents=owner(store);
        residents.activate(COLUMN);
        var first=new LiveResidentMobTracker(registry);
        equal(first.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true).size(),2);
        var target=residents.mobTarget(residents.mobViews().getFirst().entity()).orElseThrow();
        var player=new StockPlayInventoryOwner(null,7,()->true);
        var inventory=player.inventory();
        int id=StockItemData.id("minecraft:name_tag");
        var unnamed=new Stack(id,1,List.of());
        var off=PlayerInventory.Equipment.OFFHAND;
        inventory.setWorn(off,unnamed);
        equal(PreparedWorldPlay.applyResidentNameTag(residents,target,player,1,unnamed,false),false);
        equal(inventory.worn(off),unnamed);

        var name=new StringTag("Pip");
        var patch=List.of(new ScalarItemStacks.Change(ScalarItemStacks.Component.CUSTOM_NAME,
                new ScalarItemStacks.ItemLiteral(name.value())));
        var named=new Stack(id,2,patch);
        var one=new Stack(id,1,patch);
        equal(PreparedWorldPlay.applyResidentNameTag(residents,target,player,1,named,false),false);
        inventory.setWorn(off,named);
        equal(PreparedWorldPlay.applyResidentNameTag(residents,target,player,1,named,false),true);
        equal(inventory.worn(off),one);
        equal(inventory.selected(7),null);
        var update=first.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true);
        equal(update.size(),1);
        var nameField=new PlayEntityMetadata.Field(2,new PlayEntityMetadata.OptionalComponent(java.util.Optional.of(name)));
        equal(PlayEntityMetadata.read(update.getFirst()),new PlayEntityMetadata.Update(target.entity(),List.of(nameField)));
        equal(first.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true).size(),0);

        inventory.setSlot(7,7,one);
        equal(PreparedWorldPlay.applyResidentNameTag(residents,target,player,0,one,false),true);
        equal(inventory.selected(7),null);
        equal(inventory.worn(off),one);
        equal(PreparedWorldPlay.applyResidentNameTag(residents,target,player,1,one,true),true);
        equal(inventory.worn(off),one);
        equal(first.refresh(residents.mobViews(),residents.mobDeaths(),POSITION,c->true).size(),0);

        equal(residents.pendingTransfers(),true);
        residents.flush(2,()->{});
        equal(field(store,pig,"PersistenceRequired"),new ByteTag((byte)1));
        equal(field(store,pig,"CustomName"),name);
        var reopened=owner(store);
        reopened.activate(COLUMN);
        var late=new LiveResidentMobTracker(registry).refresh(reopened.mobViews(),reopened.mobDeaths(),POSITION,c->true);
        equal(PlayEntityMetadata.read(late.getLast()).fields().contains(nameField),true);
    }

    private static void checkFeeding(Path directory)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var adult=new UUID(10,1);var baby=new UUID(10,2);var acting=new UUID(10,3);
        var calf=new LinkedHashMap<String,Tag>(protectedMob(baby,"minecraft:cow",7.5,false,0).children());
        calf.put("Age",new IntTag(-2400));
        store.initializeIfAbsent(COLUMN,List.of(protectedMob(adult,"minecraft:cow",4.5,false,0),new CompoundTag(calf)),1,()->{});
        var residents=owner(store);
        residents.activate(COLUMN);
        var first=residents.mobTarget(residents.mobViews().getFirst().entity()).orElseThrow();
        var second=residents.mobTarget(residents.mobViews().getLast().entity()).orElseThrow();
        var stock=new StockPlayInventoryOwner(null,7,()->true);
        var inventory=stock.inventory();
        var off=PlayerInventory.Equipment.OFFHAND;
        int item=StockItemData.id("minecraft:wheat");
        var two=new Stack(item,2,List.of());var one=new Stack(item,1,List.of());
        inventory.setWorn(off,two);inventory.setSlot(7,7,two);
        stock.ingress().attach();
        stock.broadcastCommandInventory(ignored->{});

        var self=new java.util.ArrayList<byte[]>();
        var peers=new java.util.ArrayList<byte[]>();
        var combat=new LivePlayerCombat(new LivePlayerCombat.Fighter(){
            @Override public int entity(){return 91;}
            @Override public calcite.game.AuthoritativeMovement.Snapshot motion(){throw new AssertionError();}
            @Override public boolean alive(){return true;}
            @Override public boolean mayHarm(LivePlayerCombat.Fighter target){return false;}
            @Override public LivePlayerCombat.Attributes attackAttributes(){throw new AssertionError();}
            @Override public calcite.game.PlayerHurt.Result hurt(float damage){throw new AssertionError();}
            @Override public void damaged(LivePlayerCombat.Fighter source,calcite.game.PlayerAttack.Swing hit,
                    calcite.game.PlayerHurt.Result result){throw new AssertionError();}
        },id->java.util.Optional.empty());
        var punch=new LivePlayerPunch(91,stock,new StockPlayVitals(null),combat,peers::add);
        var codec=ScalarItemStacks.builtin().stockMapCodec();
        equal(PreparedWorldPlay.feedResident(residents,first,stock,punch,1,one,acting,false,true,self::add),AnimalGrowth.Feeding.PASS);
        equal(inventory.worn(off),two);equal(self.size(),0);equal(peers.size(),0);
        equal(PreparedWorldPlay.feedResident(residents,first,stock,punch,1,two,acting,false,true,self::add),AnimalGrowth.Feeding.STARTED_LOVE);
        equal(self.size(),2);equal(peers.size(),1);
        equal(PlayContainerPackets.readSlot(self.getFirst(),codec).slot(),(short)45);
        equal(PlayHeldInputPackets.readSwing(self.getLast()),new PlayHeldInputPackets.SwingAnimation(91,1,1,6));
        equal(PlayHeldInputPackets.readSwing(peers.getFirst()),PlayHeldInputPackets.readSwing(self.getLast()));
        equal(inventory.worn(off),one);
        equal(PreparedWorldPlay.feedResident(residents,first,stock,punch,1,one,acting,false,true,self::add),AnimalGrowth.Feeding.PASS);
        equal(inventory.worn(off),one);equal(self.size(),2);equal(peers.size(),1);

        self.clear();
        punch.tick();
        equal(PreparedWorldPlay.feedResident(residents,second,stock,punch,0,two,acting,false,true,self::add),AnimalGrowth.Feeding.FED_BABY);
        equal(self.size(),1);equal(peers.size(),1);
        equal(PlayContainerPackets.readSlot(self.getFirst(),codec).slot(),(short)43);
        for(int tick=1;tick<4;tick++)punch.tick();
        self.clear();
        equal(PreparedWorldPlay.feedResident(residents,second,stock,punch,0,one,acting,false,true,self::add),AnimalGrowth.Feeding.FED_BABY);
        equal(self.size(),1);equal(peers.size(),2);
        equal(PlayHeldInputPackets.readSwing(peers.getLast()),new PlayHeldInputPackets.SwingAnimation(91,0,1,6));
        equal(inventory.selected(7),null);
        residents.flush(2,()->{});
        equal(field(store,adult,"LoveCause"),LiveItemEntities.uuidTag(acting));
        equal(field(store,adult,"InLove"),new IntTag(600));
        equal(field(store,baby,"Age"),new IntTag(-1960));
        equal(field(store,baby,"ForcedAge"),new IntTag(440));
    }

    private static void checkAgeLock(Path directory)throws Exception {
        var store=new ItemEntityAnvil(directory);
        var baby=new UUID(11,1);
        var calf=new LinkedHashMap<String,Tag>(protectedMob(baby,"minecraft:pig",4.5,false,0).children());
        calf.put("Age",new IntTag(-200));
        store.initializeIfAbsent(COLUMN,List.of(new CompoundTag(calf)),1,()->{});
        var residents=owner(store);
        residents.activate(COLUMN);
        var target=residents.mobTarget(residents.mobViews().getFirst().entity()).orElseThrow();
        var stock=new StockPlayInventoryOwner(null,7,()->true);
        var inventory=stock.inventory();
        var off=PlayerInventory.Equipment.OFFHAND;
        int item=StockItemData.id("minecraft:golden_dandelion");
        var two=new Stack(item,2,List.of());var one=new Stack(item,1,List.of());
        inventory.setWorn(off,two);
        stock.ingress().attach();
        stock.broadcastCommandInventory(ignored->{});
        var self=new java.util.ArrayList<byte[]>();

        equal(PreparedWorldPlay.applyResidentAgeLock(residents,target,stock,1,one,false,self::add),null);
        equal(self.size(),0);
        equal(inventory.worn(off),two);
        var locked=PreparedWorldPlay.applyResidentAgeLock(residents,target,stock,1,two,false,self::add);
        checkLockSound(locked,"minecraft:item.golden_dandelion.use");
        equal(self.size(),2);
        equal(java.util.Arrays.equals(self.getFirst(),locked.packet()),true);
        var slot=PlayContainerPackets.readSlot(self.getLast(),ScalarItemStacks.builtin().stockMapCodec());
        equal(slot.slot(),(short)45);equal(slot.stack(),one);
        equal(inventory.worn(off),one);
        residents.flush(2,()->{});
        equal(field(store,baby,"AgeLocked"),new ByteTag((byte)1));
        equal(field(store,baby,"Age"),new IntTag(-24000));
        equal(field(store,baby,"PersistenceRequired"),new ByteTag((byte)1));

        self.clear();
        for(int tick=1;tick<=40;tick++)residents.tick(List.of(),tick,2);
        equal(PreparedWorldPlay.applyResidentAgeLock(residents,target,stock,1,one,false,self::add),null);
        equal(self.size(),0);
        for(int tick=41;tick<80;tick++)residents.tick(List.of(COLUMN),tick,2);
        equal(PreparedWorldPlay.applyResidentAgeLock(residents,target,stock,1,one,false,self::add),null);
        equal(self.size(),0);
        residents.tick(List.of(COLUMN),80,2);
        var unlocked=PreparedWorldPlay.applyResidentAgeLock(residents,target,stock,1,one,true,self::add);
        checkLockSound(unlocked,"minecraft:item.golden_dandelion.unuse");
        equal(self.size(),1);
        equal(inventory.worn(off),one);
        residents.flush(3,()->{});
        equal(field(store,baby,"AgeLocked"),new ByteTag((byte)0));
        equal(field(store,baby,"Age"),new IntTag(-24000));
        equal(field(store,baby,"PersistenceRequired"),new ByteTag((byte)1));
        var reopened=owner(store);
        reopened.activate(COLUMN);
        equal(reopened.mobViews().getFirst().ageLocked(),false);
    }

    private static void checkLockSound(LiveItemEntities.ResidentSound sound,String name)throws Exception {
        if(sound==null)throw new AssertionError("missing age lock sound");
        var packet=(PlaySoundPackets.At)PlaySoundPackets.decode(sound.packet());
        equal(packet.holder(),new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockBreakSoundId(name)));
        equal(packet.source(),PlaySoundPackets.Source.PLAYERS);
        equal(packet.position(),PlaySoundPackets.Position.fromBlocks(4.5,64.5,.5));
        equal(packet.volume(),1F);equal(packet.pitch(),1F);
    }

    private static boolean floatingFlag(byte[] packet)throws Exception {
        return PlayEntityMetadata.read(packet).fields().contains(
                new PlayEntityMetadata.Field(PlayEntityMetadata.NO_GRAVITY_SLOT,new PlayEntityMetadata.Flag(true)));
    }

    private static CompoundTag floating(UUID uuid,String kind,Vec3 at,String item,int flag)throws Exception {
        var map=new LinkedHashMap<String,Tag>();
        map.put("UUID",LiveItemEntities.uuidTag(uuid));
        map.put("id",new StringTag(kind));
        map.put("Pos",new ListTag(6,List.of(new DoubleTag(at.x()),new DoubleTag(at.y()),new DoubleTag(at.z()))));
        map.put("NoGravity",new IntTag(flag));
        if(kind.equals("minecraft:experience_orb"))map.put("Value",new ShortTag((short)3));
        if(item!=null)map.put("Item",StockItemData.toSavedPlay(new Stack(StockItemData.id(item),1,List.of())));
        map.put("Motion",new ListTag(6,List.of(new DoubleTag(kind.equals("minecraft:snowball")?.2:0),
                new DoubleTag(0),new DoubleTag(0))));
        return new CompoundTag(map);
    }

    private static void checkDestroyedScoreHolders(Path directory)throws Exception {
        UUID expiring=new UUID(7,9),retained=new UUID(7,10),teamOnly=new UUID(7,11);
        var world=Files.createDirectory(directory.resolve("world"));
        calcite.world.SavedWorldStartTest.setUp(world);
        var disk=new ItemEntityAnvil(directory.resolve("entities"));
        var dead=new LinkedHashMap<>(row(CORPSE,false).children());
        dead.put("DeathTime",new ShortTag((short)19));
        var expired=new LinkedHashMap<>(floating(expiring,"minecraft:item",new Vec3(4,66,4),"minecraft:stick",1).children());
        expired.put("Age",new ShortTag((short)5999));
        var teamExpired=new LinkedHashMap<>(floating(teamOnly,"minecraft:item",new Vec3(8,66,8),"minecraft:dirt",1).children());
        teamExpired.put("Age",new ShortTag((short)5999));
        var held=floating(retained,"minecraft:item",new Vec3(12,66,12),"minecraft:stone",1);
        disk.initializeIfAbsent(COLUMN,List.of(new CompoundTag(dead),new CompoundTag(expired),new CompoundTag(teamExpired),held),1,()->{});
        CompoundTag committed;
        try(var save=calcite.world.SavedWorldStart.open(world)){
            var target=save.stockScoreboard();var raw=target.data();
            var objective=new CompoundTag(Map.of("Name",new StringTag("show"),"CriteriaName",new StringTag("dummy"),
                    "DisplayName",new StringTag("show"),"RenderType",new StringTag("integer")));
            // Native parses this short alias as the same UUID but erases only
            // the canonical .toString() holder on the actual entity's death.
            var alias="0-0-3-0-7";
            var names=List.of(CORPSE.toString(),expiring.toString(),retained.toString(),alias,"ally");
            var rows=new ArrayList<Tag>();
            for(String name:names)rows.add(new CompoundTag(Map.of("Name",new StringTag(name),"Objective",new StringTag("show"),"Score",new IntTag(9))));
            var membership=new ListTag(8,List.of(new StringTag(CORPSE.toString()),new StringTag(teamOnly.toString()),new StringTag(retained.toString()),new StringTag("ally")));
            var team=new CompoundTag(Map.of("Name",new StringTag("stock"),"Players",membership));
            var fields=new LinkedHashMap<>(raw.children());fields.put("Objectives",new ListTag(10,List.of(objective)));
            fields.put("PlayerScores",new ListTag(10,rows));fields.put("DisplaySlots",new CompoundTag(Map.of("sidebar",new StringTag("show"))));
            fields.put("Teams",new ListTag(10,List.of(team)));target.checkpoint(raw,new CompoundTag(fields));
            var board=StockScoreboardCommands.open(save);
            long uuidStamp=board.stockUuidStamp();int corpseNames=board.stockUuidNames(CORPSE);
            equal(corpseNames>1,true);
            var notices=new ArrayList<byte[]>();
            var ids=new AtomicInteger();var active=new LiveItemEntities(new Air(),disk,ids::incrementAndGet,()->new UUID(8,ids.get()));
            active.bindResidentTeams(target);active.bindStockMobTeamConversions(board,notices::addAll);
            active.activate(COLUMN);equal(active.mobViews().size(),1);equal(active.views().size(),3);
            // Ordinary chunk withdrawal is not entityRemoved, including a dead
            // but retained body. The same real physical rows re-admit.
            active.unload(COLUMN);equal(notices.size(),0);equal(target.data().children().get("PlayerScores"),new ListTag(10,rows));
            equal(board.stockUuidStamp(),uuidStamp);
            active.activate(COLUMN);active.tick(List.of(COLUMN),1,2);active.flush(2,()->{});
            equal(active.mobViews().size(),0);equal(active.views().size(),1);equal(active.views().getFirst().uuid(),retained);
            var expected=List.of(
                    new calcite.wire.PlayScoreboardPackets.ResetScore(expiring.toString(),Optional.empty()).encode(),
                    new calcite.wire.PlayTeamPackets.Team("stock",new calcite.wire.PlayTeamPackets.RemovePlayers(List.of(teamOnly.toString()))).encode(),
                    new calcite.wire.PlayScoreboardPackets.ResetScore(CORPSE.toString(),Optional.empty()).encode(),
                    new calcite.wire.PlayTeamPackets.Team("stock",new calcite.wire.PlayTeamPackets.RemovePlayers(List.of(CORPSE.toString()))).encode());
            equal(notices.size(),expected.size());
            for(int i=0;i<expected.size();i++)equal(java.util.Arrays.equals(notices.get(i),expected.get(i)),true);
            equal(board.hasStockDestroyedHolder(CORPSE),false);equal(board.hasStockDestroyedHolder(expiring),false);
            equal(board.hasStockDestroyedHolder(teamOnly),false);equal(board.hasStockDestroyedHolder(retained),true);
            equal(board.stockUuidStamp(),uuidStamp+3);equal(board.stockUuidNames(CORPSE),corpseNames-1);
            equal(board.stockUuidNames(expiring),0);equal(board.stockUuidNames(teamOnly),0);
            committed=target.data();
            var survivors=((ListTag)committed.children().get("PlayerScores")).elements();
            equal(survivors.size(),3);
            for(var survivor:survivors)equal(names.subList(2,names.size()).contains(((StringTag)((CompoundTag)survivor).children().get("Name")).value()),true);
            active.unload(COLUMN);equal(notices.size(),4);
        }
        try(var save=calcite.world.SavedWorldStart.open(world)){equal(save.stockScoreboard().data(),committed);}
        equal(disk.read(COLUMN).entities().size(),1);
    }

    private static Tag field(ItemEntityAnvil store,UUID id,String name)throws Exception {
        return store.read(COLUMN).entities().stream()
                .filter(row->id.equals(LiveItemEntities.uuid(row.children().get("UUID"))))
                .findFirst().orElseThrow().children().get(name);
    }

    private static CompoundTag row(UUID uuid,boolean effect) {
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:pig"));
        fields.put("UUID",LiveItemEntities.uuidTag(uuid));
        fields.put("Pos",new ListTag(6,List.of(new DoubleTag(.5),new DoubleTag(64),new DoubleTag(.5))));
        fields.put("Health",new FloatTag(0));
        fields.put("DeathTime",new IntTag(18));
        if(effect)fields.put("active_effects",new ListTag(10,List.of(new CompoundTag(java.util.Map.of(
                "id",new StringTag("minecraft:wind_charged"),"duration",new IntTag(60))))));
        return new CompoundTag(fields);
    }

    private static LiveItemEntities owner(ItemEntityAnvil store) {
        var ids=new AtomicInteger();
        return new LiveItemEntities(new Floor(),store,ids::incrementAndGet,()->new UUID(4,ids.get()));
    }

    private static final class Floor implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 motion){throw new AssertionError("resident must not travel in this tick");}
        public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 at){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb area){return List.of();}
    }

    private static class Air implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return pos.equals(COLUMN);}
        public LiveItemEntities.Move move(Vec3 at,Vec3 motion){return new LiveItemEntities.Move(new Vec3(at.x()+motion.x(),at.y()+motion.y(),at.z()+motion.z()),motion,false);}
        public LiveItemEntities.Fluid fluid(Vec3 at){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 at){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb area){return List.of();}
    }

    private static final class RecordingAir extends Air {
        Vec3 start,end;
        @Override public LiveItemEntities.Fluid fluid(Vec3 at){
            return at.x()>1?LiveItemEntities.Fluid.WATER:LiveItemEntities.Fluid.NONE;
        }
        @Override public calcite.game.BlockRaycast.Hit traceProjectile(Vec3 from,Vec3 to){
            start=from;
            end=to;
            return null;
        }
    }

    private static void equal(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
}
