package demo;

public class EnglishGreeter implements Greeter {
    @Override
    public String greet(String name) {
        return Strings.shout("Hello " + name);
    }
}
