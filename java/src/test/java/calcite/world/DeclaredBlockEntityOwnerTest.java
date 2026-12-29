package calcite.world;

import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

public final class DeclaredBlockEntityOwnerTest {
    private static final VanillaWorldRegistries STOCK=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos POS=new ChunkPos(0,0);
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static CompoundTag tag(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static ListTag words(String... values){return new ListTag(8,Arrays.stream(values).map(v->(Tag)new StringTag(v)).toList());}
    private static GeneratedBlockDeclarations.Definition block(String name,String template,String entity){
        var fields=new LinkedHashMap<String,Tag>();fields.put("template",new StringTag(template));
        if(entity!=null)fields.put("block_entity",new StringTag(entity));
        return new GeneratedBlockDeclarations.Definition(name,tag(fields));
    }
    private static GeneratedBlockEntityDeclarations.Definition type(String name,Map<String,Tag> fields){
        return new GeneratedBlockEntityDeclarations.Definition(name,tag(fields));
    }
    private static void rejected(Runnable operation){
        try{operation.run();throw new AssertionError("invalid declaration accepted");}catch(IllegalArgumentException expected){}
    }
    private static CompoundTag savedEntity(int x,String name){
        return tag(Map.of("id",new StringTag(name),"x",new IntTag(x),"y",new IntTag(3),"z",new IntTag(0),
                "keepPacked",new ByteTag((byte)1),"calcite:placed",new ByteTag((byte)1),
                "private",new IntTag(99),"calcite:client",tag(Map.of("shown",new IntTag(x)))));
    }
    public static void main(String[] args)throws Exception {
        var box=block("probe:box","chest","probe:container");
        var cold=block("probe:cold","chest","probe:unsynced");
        var machine=block("probe:machine","stone","probe:machine_type");
        var ordinary=block("probe:ordinary","chest",null);
        var unknown=block("probe:unknown","chest","probe:missing_type");
        var mixed=new GeneratedBlockDeclarations.Definition("probe:mixed",tag(Map.of(
                "template",new StringTag("chest"),"block_entity",new StringTag("probe:mixed_type"),
                "properties",tag(Map.of("kind",words("chest","barrel"))),
                "default",tag(Map.of("kind",new StringTag("barrel"))))));
        var blocks=GeneratedBlockDeclarations.bind(List.of(box,cold,machine,ordinary,unknown,mixed));
        var registry=blocks.registry();var codec=registry.stateCodec();
        eq(blocks.blockEntities(),Map.of("probe:box","probe:container","probe:cold","probe:unsynced",
                "probe:machine","probe:machine_type","probe:unknown","probe:missing_type","probe:mixed","probe:mixed_type"));
        // The native view uses the actual block's named block_entity reference,
        // not the type's own allowed-block list; these deliberately differ.
        var definitions=List.of(type("probe:orphan",Map.of("blocks",words("probe:ordinary"))),
                type("probe:container",Map.of("blocks",words("stone","probe:cold","stone"),"sync",new FloatTag(.5f))),
                type("probe:unsynced",Map.of("blocks",words("probe:box"),"sync",new ByteTag((byte)0),"ticks",new LongTag(-2))),
                type("probe:mixed_type",Map.of()),type("probe:machine_type",Map.of()));
        var entities=GeneratedBlockEntityDeclarations.bind(blocks,definitions);
        eq(entities.types().get(0).blocks(),List.of("probe:ordinary"));
        eq(entities.types().get(1),new GeneratedBlockEntityDeclarations.Type("probe:container",
                List.of("minecraft:stone","probe:cold","minecraft:stone"),false,true));
        eq(entities.types().get(2),new GeneratedBlockEntityDeclarations.Type("probe:unsynced",
                List.of("probe:box"),true,false));
        eq(entities.viewTypes(),List.of(new StockBlockEntityView.Type("probe:orphan",List.of()),
                new StockBlockEntityView.Type("probe:container",List.of("probe:box")),
                new StockBlockEntityView.Type("probe:unsynced",List.of("probe:cold"),false),
                new StockBlockEntityView.Type("probe:mixed_type",List.of("probe:mixed")),
                new StockBlockEntityView.Type("probe:machine_type",List.of("probe:machine"))));
        rejected(()->GeneratedBlockEntityDeclarations.bind(blocks,List.of(definitions.get(0),definitions.get(0))));
        rejected(()->GeneratedBlockEntityDeclarations.bind(blocks,List.of(type("minecraft:chest",Map.of()))));
        rejected(()->GeneratedBlockEntityDeclarations.bind(blocks,List.of(type("probe:bad",Map.of("blocks",new StringTag("stone"))))));
        rejected(()->GeneratedBlockEntityDeclarations.bind(blocks,List.of(type("probe:bad",Map.of("sync",new StringTag("true"))))));

        var approved=new HashMap<Tag,String>();var shownNames=Map.of("probe:box","chest","probe:cold","chest",
                "probe:machine","stone","probe:ordinary","chest","probe:unknown","chest");
        int stockStates=STOCK.blockStates().size();
        for(int i=stockStates;i<codec.size();i++){
            String block=codec.blockName(codec.blockType(i));
            approved.put(codec.encode(i),block.equals("probe:mixed")?codec.propertyValue(i,"kind"):shownNames.get(block));
        }
        var view=StockChunkBlockView.ofDeclared(blocks,approved).withDeclaredBlockEntities(entities);
        int firstEntity=STOCK.blockEntityTypeCount();
        for(int i=0;i<definitions.size();i++)eq(view.serverEntity(definitions.get(i).name()),firstEntity+i);
        eq(view.serverEntity("probe:missing_type"),-1);eq(view.serverEntitySynced(firstEntity+2),false);
        eq(view.serverEntitySynced(firstEntity+1),true);
        int chest=STOCK.blockEntityType("minecraft:chest"),barrel=STOCK.blockEntityType("minecraft:barrel");
        var remapped=view.withStockEntityRemap(Map.of(chest,barrel,barrel,chest));
        var gotUpdate=new PlayBlockEntityDataPacket(new BlockPos(1,3,0),firstEntity+1,tag(Map.of("shown",new IntTag(1))));
        eq(PlayBlockEntityDataPacket.decode(view.projectDelta(gotUpdate.encode())).type(),chest);
        eq(PlayBlockEntityDataPacket.decode(remapped.projectDelta(gotUpdate.encode())).type(),barrel);
        for(int n:new int[]{0,3,4})eq(view.projectDelta(new PlayBlockEntityDataPacket(new BlockPos(1,3,0),
                firstEntity+n,tag(Map.of())).encode()).length,0);
        var rebound=GeneratedBlockDeclarations.bind(List.of(cold,box,ordinary,machine,mixed,unknown));
        rejected(()->StockChunkBlockView.ofDeclared(rebound,approved).withDeclaredBlockEntities(entities));

        // A physical saved FULL has both synced and unsynced custom types. Native
        // source owner excludes known unsynced before projecting the update tag.
        var world=new WorldChunk(0,1,registry.properties());
        var rows=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,codec.size(),0);
        String[] ownerBlocks={"probe:cold","probe:box","probe:mixed","probe:ordinary","probe:machine"};
        for(int i=0;i<ownerBlocks.length;i++)rows.set(i,3,0,codec.defaultState(codec.blockType(ownerBlocks[i])));
        rows.set(5,3,0,STOCK.blockStates().decode(new StringTag("minecraft:barrel")));
        rows.set(6,3,0,codec.defaultState(codec.blockType("probe:box")));
        rows.set(7,3,0,codec.defaultState(codec.blockType("probe:box"))); // missing saved entity; no live constructor
        rows.set(8,3,0,codec.defaultState(codec.blockType("probe:unknown")));
        world.restoreSection(0,rows,null);
        var doc=ChunkNbtDocument.createFull(POS,0);
        var fields=new HashMap<String,Tag>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        var fallbackTag=new LinkedHashMap<>(savedEntity(6,"probe:container").children());
        fallbackTag.remove("calcite:client");
        var saved=List.<Tag>of(savedEntity(0,"probe:unsynced"),savedEntity(1,"probe:container"),
                savedEntity(2,"probe:mixed_type"),savedEntity(3,"probe:orphan"),savedEntity(4,"probe:machine_type"),
                tag(Map.of("id",new StringTag("minecraft:barrel"),"x",new IntTag(5),"y",new IntTag(3),"z",new IntTag(0))),
                tag(fallbackTag));
        fields.put("block_entities",new ListTag(10,saved));
        doc=doc.withTag(tag(fields)).withSection(world.copySectionPalettes(ChunkSectionNbt.create(0),registry.names(),STOCK.biomes()));
        var folder=Files.createTempDirectory("declared-block-entity-view");
        try{
            try(var f=AnvilRegionFile.open(folder,0,0,true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
            var dim=new SavedChunkFeed.Dimension(0,1,false);
            var path=folder.resolve(POS.regionFilename());byte[] physical=Files.readAllBytes(path);
            for(var recipient:List.of(view,remapped)){
                var visible=SavedChunkFeed.forStockClient(folder,dim,recipient).read(POS).orElseThrow().blockEntities();
                eq(visible.size(),3);
                eq(visible.get(0).x(),1);eq((int)visible.get(0).y(),3);
                eq(visible.get(0).kind(),recipient==view?chest:barrel);
                eq(visible.get(0).data(),tag(Map.of("shown",new IntTag(1))));
                eq(visible.get(1).x(),5);eq(visible.get(1).kind(),recipient==view?barrel:chest);
                eq(visible.get(2).x(),6);eq(visible.get(2).kind(),recipient==view?chest:barrel);
                eq(visible.get(2).data(),tag(Map.of("private",new IntTag(99))));
            }
            var reopened=SavedChunkFeed.readStored(folder,dim,POS,registry).orElseThrow();
            eq(reopened.document().tag().children().get("block_entities"),fields.get("block_entities"));
            for(int i=0;i<ownerBlocks.length;i++)eq(reopened.world().block(i,3,0),codec.defaultState(codec.blockType(ownerBlocks[i])));
            // Source counterpart of native block_entity_update followed by the
            // already-approved recipient view. No caller supplies a kind/tag.
            for(var recipient:List.of(view,remapped)){
                int client=recipient==view?chest:barrel;
                for(int x:new int[]{1,6}){
                    var at=new BlockPos(x,3,0);
                    var expected=new PlayBlockEntityDataPacket(at,client,x==1?tag(Map.of("shown",new IntTag(1))):tag(Map.of("private",new IntTag(99))));
                    var packet=SavedChunkFeed.projectStoredDeclaredBlockEntityUpdate(reopened.document(),dim,recipient,at).orElseThrow();
                    check(Arrays.equals(packet,expected.encode()),"native typed standalone bytes");
                    eq(PlayBlockEntityDataPacket.decode(packet),expected);
                }
                for(int x:new int[]{0,2,3,4,5,7,8})
                    eq(SavedChunkFeed.projectStoredDeclaredBlockEntityUpdate(reopened.document(),dim,recipient,new BlockPos(x,3,0)),Optional.empty());
            }
            var manual=StockChunkBlockView.ofDeclared(blocks,approved).withBlockEntities(entities.viewTypes());
            refusesUpdate(reopened.document(),dim,manual,new BlockPos(1,3,0));
            refusesUpdate(reopened.document(),dim,view,new BlockPos(16,3,0));
            refusesUpdate(reopened.document(),dim,view,new BlockPos(1,16,0));
            var bad=new LinkedHashMap<>(reopened.document().tag().children());bad.put("isLightOn",new ByteTag((byte)0));
            refusesUpdate(reopened.document().withTag(tag(bad)),dim,view,new BlockPos(1,3,0));
            var duplicate=new ArrayList<Tag>(saved);duplicate.add(saved.get(1));
            bad=new LinkedHashMap<>(reopened.document().tag().children());bad.put("block_entities",new ListTag(10,duplicate));
            refusesUpdate(reopened.document().withTag(tag(bad)),dim,view,new BlockPos(1,3,0));
            for(var edit:List.<Map<String,Tag>>of(Map.of("id",new StringTag("probe:machine_type")),
                    Map.of("calcite:client",new StringTag("not a compound")))){
                var wrong=new ArrayList<Tag>(saved);var record=new LinkedHashMap<>(((CompoundTag)saved.get(1)).children());
                record.putAll(edit);wrong.set(1,tag(record));
                bad=new LinkedHashMap<>(reopened.document().tag().children());bad.put("block_entities",new ListTag(10,wrong));
                refusesUpdate(reopened.document().withTag(tag(bad)),dim,view,new BlockPos(1,3,0));
            }
            check(Arrays.equals(physical,Files.readAllBytes(path)),"read-only delta/source receipts did not mutate MCA");
        }finally{try(var files=Files.walk(folder)){for(var path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        System.out.println("declared block entity view: five ordered typed IDs; two physical FULL recipients; four exact state-derived standalone updates, fourteen absent/unsynced/stock requests and seven invalid controls; storage unchanged");
    }
    private static void refusesUpdate(ChunkNbtDocument doc,SavedChunkFeed.Dimension bounds,StockChunkBlockView view,BlockPos at)throws Exception{
        try{SavedChunkFeed.projectStoredDeclaredBlockEntityUpdate(doc,bounds,view,at);throw new AssertionError("invalid declared source accepted");}
        catch(java.io.IOException expected){}
    }
}
