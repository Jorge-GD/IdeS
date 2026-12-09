package demo;

public final class Strings {

    public static final String SEPARATOR = "-";
    public static final int LIMIT = 80;
    private static final String SECRET = "x";
    static int counter = 0;

    private Strings() {
    }

    public static String shout(String text) {
        return text.toUpperCase() + "!";
    }
}
