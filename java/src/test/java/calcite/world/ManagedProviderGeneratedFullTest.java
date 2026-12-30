package calcite.world;

import calcite.plugin.PluginHost;
import calcite.plugin.CalciteV1StorageWire.*;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/** Native D2648 actual unwatched completed FULL source, alongside raw proto neighbors. */
public final class ManagedProviderGeneratedFullTest {
    private static final String ID="local:realm",WORLD="102030405060708090a0b0c0d0e0f001";
    private static final ChunkPos CENTER=new ChunkPos(3,1);
    private static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static Key key(ChunkPos at){return new Key(Kind.CHUNK,new Position(at.x(),at.z()));}
    private static CompoundTag descriptor(long seed){
        var fields=new LinkedHashMap<>(ManagedProviderGeneratedPartialTest.descriptor().children());fields.put("seed",new LongTag(seed));return new CompoundTag(fields);
    }
    private static Path setup(Path temp,Path assets,long seed)throws Exception{
        Files.createDirectories(temp);Path root=temp.resolve("world"),journal=temp.resolve("journal");
        StockWorldInitializer.createFlat(root,assets,99);
        var store=root.resolve("dimensions/local/realm/storage/local");Files.createDirectories(store);
        var folder=store.getParent().getParent();
        Files.writeString(store.getParent().resolve("pin.txt"),"calcite storage pin\nformat=1\nprovider=local\nprovider-format=7\nworld="+WORLD+"\n");
        try(var out=new GZIPOutputStream(Files.newOutputStream(folder.resolve("calcite-world.dat")))){out.write(NbtCodec.writeNamed(new Named("",descriptor(seed))));}
        Files.createDirectory(journal);System.setProperty("calcite.test.provider.trace",temp.resolve("provider-trace").toString());
        System.setProperty("calcite.test.provider.journal",journal.toString());return root;
    }
    private static void exact(ManagedProviderSaveQueue q,ChunkPos at,byte[] body,ManagedProviderSaveQueue.Stage stage)throws IOException{
        var row=q.read(key(at));require(row.stage()==stage&&Arrays.equals(row.row().payload().orElseThrow().bytes(),body),"exact generated source stage/body "+at+" "+row.stage());
    }
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock assets");
        Path assets=Path.of(env),temp=Files.createTempDirectory("managed-generated-full");
        boolean dump=args.length==2&&args[0].equals("--dump-source");
        try{
            Path own=temp.resolve("negative"),root=setup(own,assets,0),journal=own.resolve("journal");
            var expected=new LinkedHashMap<ChunkPos,byte[]>();
            try(var host=new PluginHost(temp.resolve("plugin-data"),Set.of("local"))){
                host.loadTrusted(ManagedProviderRealmTest.jar(temp));
                try(var save=SavedWorldStart.open(root);var q=save.openManagedProviderQueue("local",ID,descriptor(0),journal,host)){
                    var full=q.prepareGeneratedFull(CENTER,assets);var later=q.prepareGenerated(CENTER,assets);
                    var rows=full.rows();var half=later.rows();
                    byte[] complete=rows.get(CENTER);
                    if(dump)Files.write(Path.of(args[1]),complete);
                    try(var nativeBody=ManagedProviderGeneratedFullTest.class.getResourceAsStream("native-managed-generated-full.nbt")){
                        require(nativeBody!=null,"exact native full source resource missing");
                        byte[] nativeBytes=nativeBody.readAllBytes();
                        require(Arrays.equals(nativeBytes,complete),"actual native unlit FULL source differs Java="+complete.length+" Calx="+nativeBytes.length);
                    }
                    var doc=ChunkNbtDocument.read(complete);var fields=doc.tag().children();
                    require(doc.status().orElseThrow().equals("minecraft:full")&&!fields.containsKey("isLightOn")&&!fields.containsKey("entities"),"native unwatched FULL, without invented lit or entity rows");
                    require(((CompoundTag)fields.get("Heightmaps")).children().size()==4,"actual FULL owns four heightmaps");
                    var bes=(ListTag)fields.get("block_entities");
                    require(bes.elements().size()==2&&bes.elements().stream().allMatch(t->new ByteTag((byte)0).equals(((CompoundTag)t).children().get("keepPacked"))),"actual authored dungeon chest and spawner remain fresh real FULL block entities");
                    require(half.size()==9&&ChunkNbtDocument.read(half.get(CENTER)).status().orElseThrow().equals("minecraft:initialize_light")&&later.number()>full.number(),"later independent actual proto source");
                    for(var at:rows.keySet())if(!at.equals(CENTER)){
                        require(Arrays.equals(rows.get(at),half.get(at)),"unchanged actual eight native-shaped proto bodies");
                        require(ChunkNbtDocument.read(rows.get(at)).status().orElseThrow().equals("minecraft:initialize_light"),"surrounding raw proto stage");
                    }
                    var first=rows.keySet().stream().filter(at->at.x()==2).toList();
                    require(first.size()==3,"actual refused first independent proto positions");
                    synchronized(save){
                        System.setProperty("calcite.test.provider.refuseX","2");
                        try{
                            require(q.handoffGenerated(full,first).retained()==3,"first authentic partial handoff");
                            ManagedProviderRealmTest.refused(q::flush);
                            byte[] prefix=Files.readAllBytes(journal.resolve("journal-1.bin"));
                            require(q.handoffGenerated(full,List.of(CENTER)).retained()==1,"actual finished FULL handoff joins waiting provider");
                            exact(q,CENTER,complete,ManagedProviderSaveQueue.Stage.PACKED_ASIDE);
                            require(q.handoffGenerated(later,List.of(CENTER)).dropped()==1,"newer proto may not regress retained generated FULL");
                            exact(q,CENTER,complete,ManagedProviderSaveQueue.Stage.PACKED_ASIDE);
                            ManagedProviderRealmTest.refused(q::flush);
                            byte[] appended=Files.readAllBytes(journal.resolve("journal-1.bin"));
                            require(appended.length>prefix.length&&Arrays.equals(prefix,0,prefix.length,appended,0,prefix.length),"native whole FULL appended to same exact durable prior partial prefix");
                            require(q.status().journaled()==4&&q.generatedStatus().accepted()==4&&q.generatedStatus().waiting()==0,"finished FULL acknowledgement only once journaled");
                            exact(q,CENTER,complete,ManagedProviderSaveQueue.Stage.JOURNALED);
                        }finally{System.clearProperty("calcite.test.provider.refuseX");}
                        q.flush();exact(q,CENTER,complete,ManagedProviderSaveQueue.Stage.PHYSICAL);
                        for(var at:first)exact(q,at,rows.get(at),ManagedProviderSaveQueue.Stage.PHYSICAL);
                        var remain=new LinkedHashSet<>(rows.keySet());remain.removeAll(first);remain.remove(CENTER);
                        require(q.handoffGenerated(full,remain).retained()==5,"remaining genuine proto neighbors");
                        q.flush();q.discardGenerated(later);
                        for(var at:rows.keySet()){exact(q,at,rows.get(at),ManagedProviderSaveQueue.Stage.PHYSICAL);expected.put(at,rows.get(at));}
                        require(q.generatedStatus().accepted()==9&&q.generatedStatus().dropped()==1&&save.commandSeed()==99,"nine genuine physical acknowledgements, one regression dropped, root metadata unchanged");
                    }
                    System.out.println("actual unwatched FULL: "+complete.length+" raw bytes, 2 real BE keepPacked=0, disjoint append while 3 proto rows refused, eight preserved INIT_LIGHT rows");
                }
                try(var save=SavedWorldStart.open(root);var q=save.openManagedProviderQueue("local",ID,descriptor(0),journal,host)){
                    for(var row:expected.entrySet())exact(q,row.getKey(),row.getValue(),ManagedProviderSaveQueue.Stage.PHYSICAL);
                }
                Path positive=temp.resolve("positive"),positiveRoot=setup(positive,assets,12),positiveJournal=positive.resolve("journal");
                try(var save=SavedWorldStart.open(positiveRoot);var q=save.openManagedProviderQueue("local",ID,descriptor(12),positiveJournal,host)){
                    var at=new ChunkPos(2,2);
                    ManagedProviderRealmTest.refused(()->q.prepareGeneratedFull(at,assets));
                    require(q.generatedStatus().waiting()==0&&q.status().journaled()==0&&q.read(key(at)).row().payload().isEmpty(),"actual positive native initial farm cannot fabricate FULL");
                    require(!Files.exists(positiveJournal.resolve("journal-1.bin")),"positive source no journal");
                }
            }
            System.out.println("actual D2648 generated FULL: 9 exact cold provider rows, later partial refused, positive native farm source rejected");
        }finally{
            System.clearProperty("calcite.test.provider.refuseX");System.clearProperty("calcite.test.provider.trace");System.clearProperty("calcite.test.provider.journal");
            try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}
        }
    }
}
