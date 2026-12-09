package demo;

import java.util.List;

public class AppTest {

    void runsApp() {
        new App(new SpanishGreeter()).run(List.of("luis"));
    }
}
