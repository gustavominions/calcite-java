package calcite.runtime;

import calcite.command.CommandParser;
import calcite.command.StockPlayerSelectors;
import calcite.wire.DialogPackets;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.TranslatableText;
import calcite.world.CommandSnbtPrefix;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.LinkedHashMap;
import calcite.wire.ConfigurationPackets;
import calcite.wire.NbtCodec;
import calcite.wire.MinecraftProtocol;

import static calcite.runtime.StockCommandFeedback.*;

/** Send registered or supported inline dialogs to the selected live players. */
public final class StockDialogCommand {
    private StockDialogCommand() {}

    /** Host-owned virtual dialogs, confined to the same owner thread as player ingress. */
    public static final class VirtualDialogs {
        public interface Host {
            /** Recheck the live virtual object, its owner and its viewer membership. */
            boolean owns(long object,UUID viewer);
            /** Dispatch CALL_KIND_DIALOG to the object's owner only. The returned status is ignored. */
            void answer(long object,UUID viewer,NbtCodec.CompoundTag input)throws IOException;
        }
        @FunctionalInterface public interface Sender { void send(UUID viewer,byte[] packet)throws IOException; }
        private record Active(long object,long sequence,DialogPackets.Virtual dialog) {}
        private final Host host;
        private final Sender sender;
        private final LinkedHashMap<UUID,Active> active=new LinkedHashMap<>();
        private Thread owner;
        private long sequence;
        public VirtualDialogs(Host host,Sender sender){
            this.host=java.util.Objects.requireNonNull(host);this.sender=java.util.Objects.requireNonNull(sender);
        }
        private void claim(){
            if(owner==null)owner=Thread.currentThread();
            else if(owner!=Thread.currentThread())throw new IllegalStateException("virtual dialogs belong to one player owner");
        }
        public void show(long object,UUID viewer,DialogPackets.Virtual dialog)throws IOException {
            claim();
            if(!host.owns(object,viewer))throw new IllegalArgumentException("dialog is not owned for viewer");
            long next=++sequence;
            byte[] packet=DialogPackets.write(MinecraftProtocol.State.PLAY,dialog.show(object,next));
            sender.send(viewer,packet);
            active.put(viewer,new Active(object,next,dialog));
        }
        /** Forget a dialog when ordinary commands replace it or a player leaves. */
        public void forget(UUID viewer){claim();active.remove(viewer);}
        /** Clear only viewers still showing this object. */
        public void clear(long object)throws IOException {
            claim();
            for(var viewer:List.copyOf(active.keySet())){
                var current=active.get(viewer);
                if(current!=null&&current.object()==object){
                    sender.send(viewer,DialogPackets.write(MinecraftProtocol.State.PLAY,DialogPackets.Clear.INSTANCE));
                    active.remove(viewer);
                }
            }
        }
        /** Invalid, stale and foreign clicks leave the current dialog intact. */
        public boolean receive(UUID viewer,long playerHandle,ConfigurationPackets.CustomClickAction click)throws IOException {
            claim();
            var current=active.get(viewer);
            if(current==null||!host.owns(current.object(),viewer))return false;
            var answer=current.dialog().answer(current.object(),current.sequence(),click);
            if(answer.isEmpty())return false;
            active.remove(viewer);
            host.answer(current.object(),viewer,answer.orElseThrow().input(playerHandle));
            return true;
        }
    }

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PinnedVanillaRegistrySnapshot registry,PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4||!command.startsWith("dialog "))return Optional.empty();
        var in=new StockCommandInput(command);
        in.take();
        String action=in.take();
        if(!action.equals("show")&&!action.equals("clear"))return Optional.empty();
        if(!in.more())return Optional.empty();
        String selector=in.take();
        String dialog=action.equals("show")&&in.more()?in.take():null;
        if(in.more()||action.equals("show")&&dialog==null)return Optional.empty();
        NbtCodec.Tag inline=null;
        List<NbtCodec.Tag> labels=List.of();
        List<DialogPackets.Nested> nested=List.of();
        String validation=command;
        if(dialog!=null&&dialog.startsWith("{")){
            var read=CommandSnbtPrefix.read(dialog,0);
            if(read.isEmpty()||!(read.get().value() instanceof NbtCodec.CompoundTag value)||read.get().end()!=dialog.length())
                return Optional.empty();
            try{
                var clean=DialogPackets.prepareInline(value);
                int start=command.lastIndexOf(dialog);
                validation=command.substring(0,start)+CommandSnbtPrefix.print(clean.dialog())+command.substring(start+dialog.length());
                labels=clean.labels();
                nested=clean.nested();
                inline=value;
            }catch(IllegalArgumentException unsupported){return Optional.empty();}
        }
        try {
            var parsed=CommandParser.parse(validation,permission,name->name.equals("minecraft:dialog")?registry.entryNames(name):null);
            if(parsed.output().get("error")!=null)return Optional.empty();
            for(var label:labels){
                String check="dialog show @s {type:'minecraft:notice',title:"+CommandSnbtPrefix.print(label)+"}";
                if(CommandParser.parse(check,permission,name->name.equals("minecraft:dialog")?registry.entryNames(name):null)
                        .output().get("error")!=null)return Optional.empty();
            }
            for(var child:nested)if(!validChild(child,permission,registry,0))return Optional.empty();
        } catch(CommandParser.UnsupportedArgument unsupported){return Optional.empty();}
        List<PreparedCohortService.Player> targets;
        try {targets=StockPlayerSelectors.select(selector,source,players);}
        catch(StockPlayerSelectors.UnsupportedOption unsupported){return Optional.empty();}
        if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
        DialogPackets.Packet packet;
        if(dialog==null)packet=DialogPackets.Clear.INSTANCE;
        else if(inline!=null)packet=new DialogPackets.Show(new DialogPackets.Inline(inline));
        else {
            String name=dialog.indexOf(':')<0?"minecraft:"+dialog:dialog;
            var id=registry.networkId("minecraft:dialog",name);
            if(id.isEmpty())return Optional.empty();
            packet=new DialogPackets.Show(DialogPackets.Registered.atIndex(id.getAsInt()));
        }
        access.sendTo(targets.stream().map(PreparedCohortService.Player::id).toList(),
                DialogPackets.write(calcite.wire.MinecraftProtocol.State.PLAY,packet));
        String key="commands.dialog."+action+(targets.size()==1?".single":".multiple");
        return reply(feedback,false,key,targets.size()==1?text(targets.getFirst().name()):number(targets.size()));
    }

    private static boolean validChild(DialogPackets.Nested nestedDialog,int permission,PinnedVanillaRegistrySnapshot registry,int depth)throws IOException {
        if(depth>=16)return false;
        var child=nestedDialog.value();
        if(child instanceof NbtCodec.StringTag name){
            String raw=name.value();
            if(raw.startsWith("#")){
                if(!nestedDialog.allowTag())return false;
                raw=raw.substring(1);
                String tag=raw.indexOf(':')<0?"minecraft:"+raw:raw;
                return ConfigurationPackets.readTags(registry.tagPacket()).stream()
                        .filter(group->group.registry().equals("minecraft:dialog"))
                        .flatMap(group->group.tags().stream()).anyMatch(entry->entry.name().equals(tag));
            }
            String id=raw.indexOf(':')<0?"minecraft:"+raw:raw;
            return registry.networkId("minecraft:dialog",id).isPresent();
        }
        if(!(child instanceof NbtCodec.CompoundTag map))return false;
        try{
            var clean=DialogPackets.prepareInline(map);
            String command="dialog show @s "+CommandSnbtPrefix.print(clean.dialog());
            if(CommandParser.parse(command,permission,name->name.equals("minecraft:dialog")?registry.entryNames(name):null)
                    .output().get("error")!=null)return false;
            for(var label:clean.labels()){
                String check="dialog show @s {type:'minecraft:notice',title:"+CommandSnbtPrefix.print(label)+"}";
                if(CommandParser.parse(check,permission,name->name.equals("minecraft:dialog")?registry.entryNames(name):null)
                        .output().get("error")!=null)return false;
            }
            for(var nested:clean.nested())if(!validChild(nested,permission,registry,depth+1))return false;
            return true;
        }catch(IllegalArgumentException|CommandParser.UnsupportedArgument unsupported){return false;}
    }
}
