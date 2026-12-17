package facturas;

import java.math.BigDecimal;

public record LineaFactura(String concepto, int cantidad, BigDecimal precioUnitario) {

    public BigDecimal importe() {
        return precioUnitario.multiply(BigDecimal.valueOf(cantidad));
    }
}
