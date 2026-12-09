package demo;

import java.util.List;

public class Main {

    public static void main(String[] args) {
        App app = new App(new EnglishGreeter());
        app.run(List.of("ana"));
        System.out.println(app.banner());
    }
}
