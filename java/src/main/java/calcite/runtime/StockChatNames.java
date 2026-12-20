package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/** Stock display-name components for a caller-supplied live team and rank context. */
public final class StockChatNames {
    private StockChatNames() {}
    public record TeamStyle(Tag prefix,Tag suffix,Optional<String> color) {
        public TeamStyle {
            Objects.requireNonNull(prefix); Objects.requireNonNull(suffix); color=Objects.requireNonNull(color);
            component(prefix); component(suffix);
            if(color.isPresent()&&!List.of("black","dark_blue","dark_green","dark_aqua","dark_red",
                    "dark_purple","gold","gray","dark_gray","blue","green","aqua","red",
                    "light_purple","yellow","white").contains(color.orElseThrow()))
                throw new IllegalArgumentException("invalid team color");
        }
    }

    /**
     * Build a command-local view from the owner's current scoreboard data and
     * admitted players. The caller supplies rank prefixes from its live state.
     * Malformed or unsupported team records are refused.
     */
    public static final class Context implements StockSignedMessageCommands.Names,StockSignedMessageCommands.Teams {
        private record TeamData(String name,Tag display,TeamStyle style,List<String> members) {}
        private final Map<UUID,PreparedCohortService.Player> players=new HashMap<>();
        private final Map<String,TeamData> membership=new HashMap<>();
        private final Map<UUID,Optional<Tag>> ranks=new HashMap<>();

        private Context(NbtCodec.CompoundTag data,List<PreparedCohortService.Player> current,
                Function<PreparedCohortService.Player,Optional<Tag>> rank) {
            Objects.requireNonNull(data); Objects.requireNonNull(rank);
            for(var p:current) {
                if(players.put(p.id(),p)!=null)throw new IllegalArgumentException("duplicate player");
                ranks.put(p.id(),Objects.requireNonNull(rank.apply(p)));
            }
            Tag raw=data.children().get("Teams");
            if(raw==null)return;
            if(!(raw instanceof NbtCodec.ListTag list))throw new IllegalArgumentException("invalid scoreboard teams");
            var teamNames=new java.util.HashSet<String>();
            for(var entry:list.elements()) {
                if(!(entry instanceof NbtCodec.CompoundTag team))throw new IllegalArgumentException("invalid scoreboard team");
                String name=string(team,"Name",null);
                if(name==null||!teamNames.add(name))throw new IllegalArgumentException("invalid scoreboard team name");
                Tag display=team.children().getOrDefault("DisplayName",str(name)); component(display);
                Tag prefix=team.children().getOrDefault("MemberNamePrefix",str(""));
                Tag suffix=team.children().getOrDefault("MemberNameSuffix",str(""));
                String color=string(team,"TeamColor",null);
                var style=new TeamStyle(prefix,suffix,Optional.ofNullable(color));
                var members=new ArrayList<String>();
                Tag listed=team.children().get("Players");
                if(listed!=null) {
                    if(!(listed instanceof NbtCodec.ListTag names))throw new IllegalArgumentException("invalid team members");
                    for(var member:names.elements()) {
                        if(!(member instanceof NbtCodec.StringTag s))throw new IllegalArgumentException("invalid team member");
                        members.add(s.value());
                    }
                }
                var parsed=new TeamData(name,display,style,List.copyOf(members));
                for(String member:members)if(membership.put(member,parsed)!=null)
                    throw new IllegalArgumentException("duplicate team membership");
            }
        }
        @Override public Optional<Tag> player(PreparedCohortService.Player player) {
            var known=players.get(player.id());
            if(known==null||!known.name().equals(player.name()))return Optional.empty();
            var team=Optional.ofNullable(membership.get(player.name())).map(TeamData::style);
            return Optional.of(StockChatNames.player(player.id(),player.name(),team,Optional.empty()));
        }
        @Override public Optional<Tag> sender(PreparedCohortService.Player player) {
            var name=player(player);
            if(name.isEmpty())return Optional.empty();
            var rank=ranks.get(player.id());
            if(rank==null||rank.isEmpty())return name;
            component(rank.orElseThrow());
            return Optional.of(new NbtCodec.CompoundTag(Map.of("text",str(""),
                    "extra",components(List.of(rank.orElseThrow(),name.orElseThrow())))));
        }
        @Override public Optional<StockSignedMessageCommands.Team> team(UUID source) {
            var player=players.get(source);
            if(player==null)return Optional.empty();
            var team=membership.get(player.name());
            if(team==null)return Optional.empty();
            var admitted=players.values().stream().filter(p->team.members().contains(p.name()))
                    .map(PreparedCohortService.Player::id).toList();
            return Optional.of(new StockSignedMessageCommands.Team(
                    StockChatNames.team(team.name(),team.display(),team.style().color()),admitted));
        }
    }

    public static Context context(NbtCodec.CompoundTag scoreboardData,List<PreparedCohortService.Player> players,
            Function<PreparedCohortService.Player,Optional<Tag>> ranks) {
        return new Context(scoreboardData,List.copyOf(players),ranks);
    }

    private static String string(NbtCodec.CompoundTag tag,String key,String fallback) {
        var value=tag.children().get(key);
        if(value==null)return fallback;
        if(value instanceof NbtCodec.StringTag s)return s.value();
        throw new IllegalArgumentException("invalid team field "+key);
    }
    private static void component(Tag value) {
        if(!(value instanceof NbtCodec.StringTag||value instanceof NbtCodec.CompoundTag))
            throw new IllegalArgumentException("unsupported display component");
    }

    /** An empty team or rank explicitly means the player has none. */
    public static Tag player(UUID id,String name,Optional<TeamStyle> team,Optional<Tag> rank) {
        Objects.requireNonNull(id); Objects.requireNonNull(name);
        Objects.requireNonNull(team); Objects.requireNonNull(rank);
        var fields=new LinkedHashMap<String,Tag>();
        if(team.isPresent()) {
            var style=team.orElseThrow();
            fields.put("text",str(""));
            fields.put("extra",components(List.of(style.prefix(),str(name),style.suffix())));
            style.color().ifPresent(c->fields.put("color",str(c)));
        } else fields.put("text",str(name));
        fields.put("click_event",new NbtCodec.CompoundTag(Map.of(
                "action",str("suggest_command"),"command",str("/tell "+name+" "))));
        long high=id.getMostSignificantBits(),low=id.getLeastSignificantBits();
        var entity=new LinkedHashMap<String,Tag>();
        entity.put("action",str("show_entity"));entity.put("id",str("minecraft:player"));
        entity.put("uuid",new NbtCodec.IntArrayTag(new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low}));
        entity.put("name",str(name));
        fields.put("hover_event",new NbtCodec.CompoundTag(entity));
        fields.put("insertion",str(name));
        Tag decorated=new NbtCodec.CompoundTag(fields);
        if(rank.isEmpty())return decorated;
        return new NbtCodec.CompoundTag(Map.of("text",str(""),
                "extra",components(List.of(rank.orElseThrow(),decorated))));
    }

    /** A team name as displayed in team messages, including its interactive style. */
    public static Tag team(String name,Tag display,Optional<String> color) {
        Objects.requireNonNull(name); Objects.requireNonNull(display); Objects.requireNonNull(color);
        var inner=new LinkedHashMap<String,Tag>();
        if(display instanceof NbtCodec.CompoundTag c)inner.putAll(c.children());
        else if(display instanceof NbtCodec.StringTag s)inner.put("text",s);
        else throw new IllegalArgumentException("unsupported team display component");
        inner.put("insertion",str(name));
        inner.put("hover_event",new NbtCodec.CompoundTag(Map.of("action",str("show_text"),"value",str(name))));
        var fields=new LinkedHashMap<String,Tag>();
        fields.put("translate",str("chat.square_brackets"));
        fields.put("with",components(List.of(new NbtCodec.CompoundTag(inner))));
        color.ifPresent(c->fields.put("color",str(c)));
        fields.put("hover_event",new NbtCodec.CompoundTag(Map.of("action",str("show_text"),
                "value",new NbtCodec.CompoundTag(Map.of("translate",str("chat.type.team.hover"))))));
        fields.put("click_event",new NbtCodec.CompoundTag(Map.of(
                "action",str("suggest_command"),"command",str("/teammsg "))));
        return new NbtCodec.CompoundTag(fields);
    }

    private static NbtCodec.StringTag str(String text){return new NbtCodec.StringTag(text);}
    private static NbtCodec.ListTag components(List<Tag> values) {
        var out=new ArrayList<Tag>();
        for(var value:values)out.add(value instanceof NbtCodec.StringTag
                ?new NbtCodec.CompoundTag(Map.of("text",value)):value);
        return new NbtCodec.ListTag(10,out);
    }
}
