package calcite.world;

import calcite.runtime.StockMapScaling;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One exact already-owned ordinary map's immutable periodic save. Only the
 * actual forced stage inode may replace its before-image while the live owner
 * keeps changing the in-memory map. No other physical source is accepted. */
final class StockMapCheckpointCut {
    /**
     * A sealed set of the already admitted ordinary journaled rows, in the
     * existing owner's order. Only the encoded image is shared with a
     * future save generation. The live store never hands over its dirty
     * markers, and no file is staged, journaled or moved by capture.
     */
    static final class Group {
        static final class Row{
            final StockMapCheckpointCut cut;
            private final byte[] exact;
            Row(StockMapCheckpointCut cut)throws IOException{
                // The selecting owner just validated this before-image.
                // Revalidate at physical issue; do not scan the file twice
                // during the same synchronous capture.
                this.cut=cut;
                exact=WorldTimeFiles.encodeOwnedMap(cut.source(),cut.data.packedData());
            }
            byte[] exact(){return exact.clone();}
        }
        static final class Receipt{
            private final Group group;
            private final List<WorldTimeFiles.Image> files;
            private Receipt(Group group,List<WorldTimeFiles.Image> files){this.group=group;this.files=List.copyOf(files);}
        }
        private final Object owner;
        private final StockWorldRescue journal;
        private final long generation,tick;
        private final List<Row> rows;
        private boolean issued,accepted;
        Group(Object owner,StockWorldRescue journal,long generation,long tick,List<StockMapCheckpointCut> cuts)throws IOException{
            if(owner==null||journal==null||cuts.size()<2||cuts.size()>32)throw new IOException("outside ordinary map group");
            this.owner=owner;this.journal=journal;this.generation=generation;this.tick=tick;
            var selected=new ArrayList<Row>();long total=0;
            for(var cut:cuts){
                var row=new Row(cut);total+=cut.source().bytes().length+(long)row.exact.length;
                if(total>8L<<20)throw new IOException("ordinary map capture exceeds held-byte budget");
                selected.add(row);
            }
            rows=List.copyOf(selected);
        }
        List<Row> rows(){return rows;}
        long tick(){return tick;}
        void require(Object current,StockWorldRescue log,long ordinal,long at)throws IOException{
            if(owner!=current||journal!=log||generation!=ordinal||tick!=at||accepted)
                throw new IOException("stale ordinary map capture");
        }
        Receipt publish(Runnable begins,WorldTimeFiles.OrdinaryMapJournal journal,WorldTimeFiles.Witness published)throws IOException{
            if(issued)throw new IOException("ordinary map cut already issued");
            issued=true;
            WorldTimeFiles.writeOrdinaryMapCut(rows,begins,journal,published);
            var completed=new ArrayList<WorldTimeFiles.Image>(rows.size());
            for(var row:rows){
                var saved=row.cut.saved;
                if(saved==null||!Arrays.equals(row.exact,saved.bytes()))throw new IOException("ordinary map physical receipt differs");
                completed.add(saved);
            }
            return new Receipt(this,completed);
        }
        List<WorldTimeFiles.Image> accept(Receipt receipt)throws IOException{
            if(accepted||receipt==null||receipt.group!=this||!issued)throw new IOException("foreign ordinary map receipt");
            accepted=true;return receipt.files;
        }
    }

    record Identity(Path path,Object key) {
        static Identity directory(Path path)throws IOException{
            var a=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!a.isDirectory())throw new IOException("map checkpoint directory changed: "+path);
            return a.fileKey()==null?null:new Identity(path,a.fileKey());
        }
        void verifyDirectory()throws IOException{
            if(!equals(directory(path)))throw new IOException("map checkpoint directory identity changed: "+path);
        }
        static Identity file(Path path)throws IOException{
            var a=Files.readAttributes(path,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!a.isRegularFile()||a.fileKey()==null)return null;
            try{
                if(!Integer.valueOf(1).equals(Files.getAttribute(path,"unix:nlink",NOFOLLOW_LINKS)))return null;
            }catch(UnsupportedOperationException|IllegalArgumentException unsupported){return null;}
            return new Identity(path,a.fileKey());
        }
    }
    record Parents(List<Identity> directories) {
        static Parents capture(Path root,Path dir)throws IOException{
            var rows=new ArrayList<Identity>();
            for(Path p=dir;;p=p.getParent()){
                var id=Identity.directory(p);
                if(id==null)return null;
                rows.add(id);
                if(p.equals(root))return new Parents(List.copyOf(rows));
                if(!p.startsWith(root))throw new IOException("map checkpoint path outside owner");
            }
        }
        void verify()throws IOException{for(var row:directories)row.verifyDirectory();}
    }

    private record Physical(WorldTimeFiles.Image image,Identity identity){
        void verify()throws IOException{
            if(!identity.equals(Identity.file(image.path())))throw new IOException("map checkpoint source identity changed: "+image.path());
            image.verifyWritable();
            if(!identity.equals(Identity.file(image.path())))throw new IOException("map checkpoint source changed during read: "+image.path());
        }
    }
    final int id;
    final StockMapScaling.MapData data;
    private final Physical before;
    private final Parents parents;
    private volatile Physical staged;
    volatile WorldTimeFiles.Image saved;

    static StockMapCheckpointCut capture(int id,StockMapScaling.MapData data,WorldTimeFiles.Image source,Parents parents)throws IOException{
        var identity=Identity.file(source.path());
        return identity==null?null:new StockMapCheckpointCut(id,data,new Physical(source,identity),parents);
    }
    private StockMapCheckpointCut(int id,StockMapScaling.MapData data,Physical before,Parents parents){
        this.id=id;this.data=data;this.before=before;this.parents=parents;
    }

    // An already authorized younger in-memory edit still checks an exact
    // writable physical source. During the atomic rename only the original
    // before-image or the specifically staged, forced inode can be current.
    // Durable success and the live source update still await the worker
    // receipt; an ambiguous force fences the entire existing map owner.
    void verifyLive()throws IOException{
        parents.verify();
        Physical exact=staged;
        var current=Identity.file(before.image.path());
        if(before.identity.equals(current)){
            try{before.verify();}
            catch(IOException moved){
                // A caught atomic move may have crossed this bounded read.
                // Retry only the actual stage, never an arbitrary current file.
                exact=staged;
                if(exact==null||!exact.identity.equals(Identity.file(before.image.path())))throw moved;
                exact.verify();
            }
        }else if(exact!=null&&exact.identity.equals(current))exact.verify();
        else{
            exact=staged;
            if(exact==null||!exact.identity.equals(Identity.file(before.image.path())))
                throw new IOException("map checkpoint source is neither the held before-image nor stage");
            exact.verify();
        }
        parents.verify();
    }

    boolean publishing(){return staged!=null;}

    WorldTimeFiles.Image source(){return before.image;}
    void verifySource()throws IOException{parents.verify();before.verify();parents.verify();}

    void prepared(WorldTimeFiles.Staged stage)throws IOException{
        if(!stage.target().equals(before.image.path()))
            throw new IOException("map checkpoint staged unexpected target");
        Path temporary=stage.temporary();
        if(!temporary.getParent().equals(before.image.path().getParent()))
            throw new IOException("map checkpoint staged outside held directory");
        parents.verify();before.verify();
        var identity=Identity.file(temporary);
        if(identity==null)throw new IOException("map checkpoint stage lacks exclusive physical identity");
        var bytes=WorldTimeFiles.Image.capture(temporary);
        if(!identity.equals(Identity.file(temporary)))throw new IOException("map checkpoint stage changed");
        parents.verify();
        staged=new Physical(new WorldTimeFiles.Image(before.image.path(),bytes.bytes(),bytes.digest()),
                new Identity(before.image.path(),identity.key()));
    }

    void beforeMove(WorldTimeFiles.Staged stage)throws IOException{
        if(!stage.target().equals(before.image.path()))
            throw new IOException("map checkpoint move target changed");
        Path temporary=stage.temporary();
        parents.verify();before.verify();
        var exact=staged;
        var candidate=new Physical(new WorldTimeFiles.Image(temporary,exact.image.bytes(),exact.image.digest()),
                new Identity(temporary,exact.identity.key()));
        candidate.verify();parents.verify();
    }

    void accepted(WorldTimeFiles.Image image)throws IOException{
        parents.verify();
        var exact=staged;
        if(exact==null)before.verify();
        else{
            if(!image.digest().equals(exact.image.digest()))throw new IOException("map checkpoint physical receipt differs");
            exact.verify();
        }
        parents.verify();saved=image;
    }

    void write()throws IOException{
        verifySource();
        var image=WorldTimeFiles.writeOwnedMapData(before.image,data.packedData(),files->{
            if(files.size()!=1)throw new IOException("map checkpoint staged unexpected target");
            prepared(files.getFirst());
        },files->{
            if(files.size()!=1)throw new IOException("map checkpoint move target changed");
            beforeMove(files.getFirst());
        });
        accepted(image);
    }
}
