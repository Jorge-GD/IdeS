package facturas;

import java.math.BigDecimal;

public enum TipoIva {
    GENERAL("0.21"),
    REDUCIDO("0.10"),
    SUPERREDUCIDO("0.04");

    private final BigDecimal porcentaje;

    TipoIva(String porcentaje) {
        this.porcentaje = new BigDecimal(porcentaje);
    }

    public BigDecimal porcentaje() {
        return porcentaje;
    }
}
