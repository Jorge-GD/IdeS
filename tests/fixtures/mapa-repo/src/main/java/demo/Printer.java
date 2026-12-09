package demo;

public class Printer {

    public void print(String text) {
        System.out.println(text);
    }

    public void print(String text, int times) {
        for (int i = 0; i < times; i++) {
            print(text);
        }
    }

    public void print(Object value) {
        System.out.println(value);
    }

    public Printer indent(int width) {
        return this;
    }

    public Printer prefix(String mark) {
        return this;
    }
}
