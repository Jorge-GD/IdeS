package facturas;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CalculadorIvaTest {

    private final CalculadorIva calculador = new CalculadorIva();

    @Test
    void calculaElIvaGeneral() {
        BigDecimal iva = calculador.calcular(new BigDecimal("100.00"), TipoIva.GENERAL);
        assertEquals(new BigDecimal("21.00"), iva);
    }

    @Test
    void redondeaAlCentimo() {
        BigDecimal iva = calculador.calcular(new BigDecimal("10.05"), TipoIva.REDUCIDO);
        assertEquals(new BigDecimal("1.01"), iva);
    }
}
