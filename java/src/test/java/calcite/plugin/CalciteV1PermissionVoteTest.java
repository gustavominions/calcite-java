package calcite.plugin;

import java.util.UUID;

public final class CalciteV1PermissionVoteTest {
    private static final UUID ID = new UUID(1, 2);
    private static final long PLAYER = CalciteV1.Handle.make(1, 0, 1).raw();

    private static boolean allows(CalciteV1Providers providers, CalciteV1Providers.Invoker invoke) {
        var service = new CalciteV1PermissionService(h -> new CalciteV1PermissionService.Subject(ID, 4),
                providers.permissions(null, invoke));
        return service.allows(PLAYER, "fixture.use");
    }

    private static CalciteV1Providers.Reply reply(int status, int... bytes) {
        byte[] output = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) output[i] = (byte)bytes[i];
        return new CalciteV1Providers.Reply(status, output);
    }

    public static void main(String[] args) {
        var providers = new CalciteV1Providers();
        if (!allows(providers, (c, in) -> { throw new AssertionError("no provider"); }))
            throw new AssertionError("no provider should leave the node to its default");
        try (var stage = providers.begin("fixture")) {
            if (stage.claim(12, "*", 1, 0).status() != 0) throw new AssertionError("claim");
            stage.finish(true);
        }
        providers.freeze();
        if (allows(providers, (c, in) -> reply(-1, 1))) throw new AssertionError("failed call granted");
        if (allows(providers, (c, in) -> null)) throw new AssertionError("no result granted");
        if (allows(providers, (c, in) -> { throw new IllegalStateException(); })) throw new AssertionError("fault granted");
        if (allows(providers, (c, in) -> reply(0, 0))) throw new AssertionError("denial ignored");
        if (!allows(providers, (c, in) -> reply(0, 1))) throw new AssertionError("grant ignored");
        if (!allows(providers, (c, in) -> reply(0, 2))
                || !allows(providers, (c, in) -> reply(0, 9))
                || !allows(providers, (c, in) -> reply(0))) throw new AssertionError("successful no-op vote changed");
        System.out.println("CalciteV1PermissionVoteTest: ok");
    }
}
