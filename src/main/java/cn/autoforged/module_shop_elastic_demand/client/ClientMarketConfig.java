package cn.autoforged.module_shop_elastic_demand.client;

/** Latest tier policy sent by the server for the embedded settings page. */
public final class ClientMarketConfig {
    private static volatile String json = "";
    private static volatile String message = "";
    private static volatile boolean ok = true;
    private static volatile boolean received;
    private static volatile long version;

    private ClientMarketConfig() {
    }

    static void accept(boolean success, String text, String storedJson) {
        if (storedJson != null && !storedJson.isBlank()) json = storedJson;
        message = text == null ? "" : text;
        ok = success;
        received = true;
        version++;
    }

    public static String json() { return json; }
    public static String message() { return message; }
    public static boolean ok() { return ok; }
    public static boolean received() { return received; }
    public static long version() { return version; }

    static void reset() {
        json = "";
        message = "";
        ok = true;
        received = false;
        version++;
    }
}
