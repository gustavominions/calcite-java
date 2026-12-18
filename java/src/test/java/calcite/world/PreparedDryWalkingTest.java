package calcite.world;

import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.PlayJoinBootstrap;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class PreparedDryWalkingTest {
    private static final Result PLAYER=new Result(new LoginPackets.Profile(new UUID(501,840),"DryFixture",List.of()),
            ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final ChunkPos WET=new ChunkPos(2,1);

    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("calcite-dry-cohort");
        try {
            SavedWorldStartTest.setUp(root);
            var states=VanillaWorldRegistries.v26_4_1().blockStates();
            var water=new StringTag("minecraft:water");
            var stairs=new CompoundTag(Map.of("id",new StringTag("minecraft:oak_stairs"),"properties",new CompoundTag(Map.of(
                    "facing",new StringTag("north"),"half",new StringTag("bottom"),"shape",new StringTag("straight"),"waterlogged",new StringTag("true")))));
            for(int state:new int[]{states.decode(water),states.decode(stairs)}) {
                writeWetBlock(root,states,state);
                try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root)) {
                    try(var ignored=PreparedWorldPlay.prepareDryWalking(world,PLAYER,()->17,
                            ()->{throw new AssertionError("wet cohort allocated an entity");},
                            (ack,saved,placed,pos)->{throw new AssertionError("wet cohort built a join");})) {
                        throw new AssertionError("fluid outside the spawn column was not refused");
                    }catch(IOException refused) {
                        if(!"dry walking cohort contains fluid".equals(refused.getMessage()))throw refused;
                    }
                    try(var unused=world.reservePlayer(PLAYER)){ /* failed prepare released the same reservation */ }
                }
            }
            writeWetBlock(root,states,states.decode(new StringTag("minecraft:air")));
            unsupportedFooting(root);
            System.out.println("Dry walking guard: saved water, waterlogged stairs and an unsupported starting pose refused");
        }finally{
            try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static void unsupportedFooting(Path root)throws Exception {
        var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        saves.save(PLAYER.profile().id(),PlayerSaveFiles.withPose(null,"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,65,8.5),new SavedPlayerPosition.Rotation(90,0)));
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);var peer=Executors.newVirtualThreadPerTaskExecutor();
                var play=PreparedWorldPlay.prepareDryWalking(world,PLAYER,()->17,()->17,
                        (ack,saved,placed,pos)->{throw new AssertionError("unsupported standing pose built a join");})) {
            var running=peer.submit(()->{
                play.runLocal(new PreparedWorldPlay.LocalPeer() {
                    @Override public void acknowledgePreparedSpawn() {}
                    @Override public void joined(PlayJoinBootstrap.Bootstrap bootstrap,List<byte[]> beforeChunks){throw new AssertionError("unsupported pose joined");}
                    @Override public byte[] receive(){throw new AssertionError("unsupported pose read Play");}
                    @Override public void send(byte[] body){throw new AssertionError("unsupported pose sent Play");}
                    @Override public void stopReading() {}
                });
                return null;
            });
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
            while(!running.isDone()&&System.nanoTime()<deadline){play.tick(0);Thread.sleep(1);}
            try{running.get(2,TimeUnit.SECONDS);throw new AssertionError("unsupported pose accepted");}
            catch(ExecutionException denied){
                if(!"dry walking requires a clear supported standing position".equals(denied.getCause().getMessage()))throw denied;
            }
        }
    }

    private static void writeWetBlock(Path root,ChunkSectionNbt.Registry states,int state)throws IOException {
        var path=root.resolve("dimensions/minecraft/overworld/region");
        try(var file=AnvilRegionFile.open(path,WET.regionX(),WET.regionZ(),false)) {
            var old=ChunkNbtDocument.read(file.read(WET).orElseThrow());
            var section=ChunkSectionNbt.create(4);
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
            blocks.set(3,1,4,state);
            old.withSection(section.withPalette(RuntimePalette.Kind.BLOCK_STATES,states,blocks))
                    .writeTo(file,AnvilCompression.DEFLATE,77);
        }
    }
}
