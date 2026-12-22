package calcite;

public final class OnlineConnectionSettingsTest {
    public static void main(String[] args) {
        if(OnlineServer.pendingConnections(null)!=32||OnlineServer.pendingConnections("broken")!=32||
                OnlineServer.pendingConnections("2147483648")!=32||OnlineServer.pendingConnections("0")!=0||
                OnlineServer.pendingConnections("-1")!=0||OnlineServer.pendingConnections("7")!=7)
            throw new AssertionError("pending-connections-per-address");
    }
}
