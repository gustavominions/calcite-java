package calcite.world;

import calcite.runtime.StockMapScaling;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** One exact already-owned ordinary map's immutable periodic save. Only the
 * actual forced stage inode may replace its before-image while the live owner
 * keeps changing the in-memory map. No other physical source is accepted. */
final class StockMapCheckpointCut {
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
