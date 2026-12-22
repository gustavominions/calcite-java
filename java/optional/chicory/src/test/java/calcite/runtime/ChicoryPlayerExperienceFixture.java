package calcite.runtime;

import calcite.game.Vec3;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;

public final class ChicoryPlayerExperienceFixture {
    private static final UUID ID=new UUID(19,1);
    private static final long WORLD=CalciteV1.Handle.make(3,0,1).raw();
    private static void check(boolean condition){if(!condition)throw new AssertionError();}
    private static CalciteV1PlayerView.Player player(int slot,long region){
        var id=new CalciteV1PlayerView.Identity(CalciteV1.Handle.make(1,slot,1).raw(),"p"+slot,slot==1?ID:new UUID(19,slot));
        return new CalciteV1PlayerView.Player(id,WORLD,0,64,0,0,0,new CalciteV1PlayerView.WireName(new byte[0],0),
                0,region,0,0,"",false,20,5,0);
    }
    public static void run()throws Exception{
        var wasm=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/player-experience.hex")).replaceAll("\\s",""));
        var root=Files.createTempDirectory("wasm-player-xp");var where=new Vec3(-2.8125,64.5,-1.625);
        try{
            for(boolean grant:List.of(false,true)){
                var vitals=new StockPlayVitals(null);
                var world=new LiveBlockPublications();var seeds=world.soundSeeds("minecraft:overworld");
                check(seeds==world.soundSeeds("minecraft:overworld"));
                check(world.soundSeeds("minecraft:the_end").getAsLong()==RegionCounters.mix(RegionCounters.GOLDEN));
                check(seeds.getAsLong()==RegionCounters.mix(RegionCounters.GOLDEN)); // an earlier unrelated sound
                var sounds=new ArrayList<byte[]>();var acks=new ArrayList<byte[]>();
                var owner=new PreparedCohortService.PluginExperiencePlayers(){
                    int last;
                    public Optional<PlayJoinPackets.Abilities> abilities(UUID p){throw new AssertionError();}
                    public Optional<List<Optional<ScalarItemStacks.Stack>>> inventory(UUID p){throw new AssertionError();}
                    public boolean mode(UUID p,PlayJoinPackets.GameMode mode){throw new AssertionError();}
                    public boolean abilities(UUID p,PlayJoinPackets.Abilities value){throw new AssertionError();}
                    public void food(UUID p,int food,float saturation){throw new AssertionError();}
                    public boolean hasExperienceOwner(UUID p){return p.equals(ID);}
                    public void experience(UUID p,int points)throws java.io.IOException{
                        check(p.equals(ID));int prev=vitals.status().experience().level();
                        vitals.givePluginExperience(points);
                        var sound=PreparedWorldPlay.levelUpPacket(prev,vitals.status().experience().level(),last,101,where,seeds);
                        if(sound!=null){sounds.add(sound);last=101;}
                    }
                };
                var messages=new CalciteV1PlayerMessages(()->(p,b)->{check(p.equals(ID));acks.add(b);return true;},
                        new CalciteV1PlayerControls(()->owner));
                try(var data=new CalciteV1DataService(root,new CalciteV1DataService.Owners(){
                    public UUID player(long h){return null;}public String world(long h){return null;}
                });var host=new CalciteV1CohortHost(new CalciteV1EndpointSession.Services(new CalciteV1PermissionService(h->null,null),
                        data,new CalciteV1GlobalTaskService(16),null,null,null,null,null,null,messages))){
                    check(host.loadTrusted("points",grant?5:1,1,ChicoryEndpoint.module("points",wasm),0).status()==0);
                    host.start(0);var p=player(1,3);
                    var view=new CalciteV1PlayerView(List.of(p,player(2,7)),List.of(),null,List.of(),null,null);
                    for(int i=0;i<3;i++){
                        host.changedWorld(CalciteV1AdmissionView.Region.forOwner(3,WORLD),view,p.identity().handle(),
                                CalciteV1.Handle.make(3,1,1).raw(),WORLD,i);
                        int expected=grant?(i==2?55:59):0;
                        var notify=vitals.takePluginExperience(1);
                        check(vitals.status().score()==expected&&vitals.status().experience().total()==expected);
                        check(acks.size()==(grant&&i>0?i:i+1));
                        check(notify.size()==(grant&&i!=1?2:0));
                        if(!notify.isEmpty()){
                            var xp=PlayRespawnPackets.readExperience(notify.get(0));
                            check(xp.equals(vitals.status().experience())&&xp.level()==5&&xp.total()==expected);
                            var entity=PlayEntityMetadata.read(notify.get(1));
                            check(entity.entity()==1&&entity.fields().equals(List.of(new PlayEntityMetadata.Field(18,
                                    new PlayEntityMetadata.IntegerField(1,expected)))));
                        }
                        check(vitals.takePluginExperience(1).isEmpty());
                    }
                }
                check(sounds.size()==(grant?1:0));
                if(grant){
                    var sound=(PlaySoundPackets.At)PlaySoundPackets.decode(sounds.getFirst());
                    check(sound.seed()==RegionCounters.mix(2*RegionCounters.GOLDEN)&&sound.pitch()==1
                            &&sound.volume()==(5/30f)*0.75f&&sound.source()==PlaySoundPackets.Source.PLAYERS
                            &&sound.position().equals(PlaySoundPackets.Position.fromBlocks(where.x(),where.y(),where.z())));
                    check(PreparedWorldPlay.levelUpPacket(9,10,101,201,where,()->{throw new AssertionError();})==null);
                    var save=new PlayerSaveFiles(root.resolve("xp-player-save"),Clock.systemUTC());
                    save.save(ID,StockPlayVitals.merge(new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION))),vitals.snapshot()));
                    var restored=new StockPlayVitals(save.load(ID).orElseThrow().data());
                    check(restored.status().score()==55&&restored.status().experience().equals(vitals.status().experience()));
                    restored.givePluginExperience(-100);
                    check(restored.status().score()==-45&&restored.status().experience().equals(new PlayRespawnPackets.Experience(0,0,0)));
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory player XP: grant, signed points, coalescing, rollback, score, sound seed and reopen passed");
    }
}
