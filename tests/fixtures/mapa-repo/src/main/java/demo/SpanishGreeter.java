package demo;

public class SpanishGreeter implements Greeter {
    @Override
    public String greet(String name) {
        return Strings.shout("Hola " + name);
    }
}
