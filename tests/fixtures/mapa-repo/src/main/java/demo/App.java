package demo;

import java.util.List;

public class App {

    private final Greeter greeter;
    private final Printer printer = new Printer();

    public App(Greeter greeter) {
        this.greeter = greeter;
    }

    public void run(List<String> names) {
        names.forEach(n -> printer.print(greeter.greet(n)));
        printer.print("fin", 2);
        printer.indent(2).prefix("> ").print(Strings.SEPARATOR);
    }

    public String banner() {
        return Strings.shout("app");
    }
}
