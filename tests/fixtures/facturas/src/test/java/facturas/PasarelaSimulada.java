package facturas;

import java.math.BigDecimal;

/** Pasarela de pruebas: falla las primeras veces que se le pide cobrar. */
class PasarelaSimulada implements PasarelaPago {

    private int fallosPendientes;
    private int llamadas;

    PasarelaSimulada(int fallosAntesDeCobrar) {
        this.fallosPendientes = fallosAntesDeCobrar;
    }

    @Override
    public boolean cobrar(String cliente, BigDecimal importe) {
        llamadas++;
        if (fallosPendientes > 0) {
            fallosPendientes--;
            return false;
        }
        return true;
    }

    int llamadas() {
        return llamadas;
    }
}
