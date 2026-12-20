package calcite.command;

import calcite.runtime.PreparedCohortService.Player;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Resolves message selectors using a live player context. Entity selectors and
 * options requiring unavailable world state are refused before producing text.
 */
public final class SignedMessageSelectors {
    private SignedMessageSelectors() {}

    public static Optional<Tag> resolve(String text,int permission,Player source,List<Player> players,
            Function<Player,Tag> displayName) {
        Objects.requireNonNull(text); Objects.requireNonNull(source);
        Objects.requireNonNull(players); Objects.requireNonNull(displayName);
        if(permission<0||permission>4||text.length()>256)throw new IllegalArgumentException("invalid message context");
        if(permission<2)return Optional.empty();
        var reader=new CommandReader(text,0);
        var extra=new ArrayList<Tag>();
        int end=0;
        String initial=null;
        while(reader.more()) {
            int start=text.indexOf('@',reader.at);
            if(start<0)break;
            reader.at=start;
            try {
                CommandSelectors.parse(reader,Grammar.ENTITIES,true);
            } catch(CommandReader.Syntax invalid) {
                if(invalid.key.equals("argument.entity.selector.missing")
                        ||invalid.key.equals("argument.entity.selector.unknown")){
                    reader.at=start+1;
                    continue;
                }
                throw new IllegalArgumentException("invalid message selector",invalid);
            }
            String selector=text.substring(start,reader.at);
            // Entity selectors can include non-player entities absent from this context.
            if(selector.charAt(1)=='e'||selector.charAt(1)=='n')
                throw new IllegalArgumentException("entity message selector requires world context");
            List<Player> picked=StockPlayerSelectors.select(selector,source,players);
            if(initial==null)initial=text.substring(0,start);
            else if(start>end)extra.add(new NbtCodec.StringTag(text.substring(end,start)));
            extra.add(joinNames(picked,displayName));
            end=reader.at;
        }
        if(initial==null)return Optional.empty();
        if(end<text.length())extra.add(new NbtCodec.StringTag(text.substring(end)));
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("text",new NbtCodec.StringTag(initial));
        fields.put("extra",new NbtCodec.ListTag(10,asComponents(extra)));
        return Optional.of(new NbtCodec.CompoundTag(fields));
    }

    private static Tag joinNames(List<Player> players,Function<Player,Tag> names) {
        if(players.isEmpty())return new NbtCodec.StringTag("");
        if(players.size()==1)return Objects.requireNonNull(names.apply(players.getFirst()));
        var children=new ArrayList<Tag>();
        for(var player:players) {
            if(!children.isEmpty())children.add(new NbtCodec.CompoundTag(java.util.Map.of(
                    "text",new NbtCodec.StringTag(", "),"color",new NbtCodec.StringTag("gray"))));
            children.add(Objects.requireNonNull(names.apply(player)));
        }
        return new NbtCodec.CompoundTag(java.util.Map.of("text",new NbtCodec.StringTag(""),
                "extra",new NbtCodec.ListTag(10,asComponents(children))));
    }

    // NBT lists are homogeneous. Wrap literal components to preserve mixed child styles.
    private static List<Tag> asComponents(List<Tag> children) {
        return children.stream().map(t->t instanceof NbtCodec.StringTag
                ?new NbtCodec.CompoundTag(java.util.Map.of("text",t)):t).toList();
    }
    private static final class Grammar {
        static final java.util.Set<String> ENTITIES=CommandGrammar.load().entities;
    }
}
