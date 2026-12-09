package demo;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class CalcTest {

    @Test
    public void sumaDosYTres() {
        assertEquals(5, Calc.suma(2, 3));
    }
}
