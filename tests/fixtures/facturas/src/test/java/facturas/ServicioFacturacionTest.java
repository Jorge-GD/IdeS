package facturas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ServicioFacturacionTest {

    private final Clock reloj = Clock.fixed(Instant.parse("2026-03-02T09:00:00Z"), ZoneOffset.UTC);

    private ServicioFacturacion servicio(PasarelaPago pasarela) {
        return new ServicioFacturacion(new RepositorioFacturas(), pasarela, new CalculadorIva(),
                new NotificadorCobro(), reloj);
    }

    private Factura unaFactura() {
        return new Factura("F-2026-001", "Talleres Norte", TipoIva.GENERAL)
                .agregar(new LineaFactura("Mantenimiento", 2, new BigDecimal("50.00")));
    }

    @Test
    void emiteConIva() {
        Factura factura = servicio(new PasarelaSimulada(0)).emitir(unaFactura());
        assertEquals(new BigDecimal("121.00"), factura.total());
    }

    @Test
    void reintenta() {
        PasarelaSimulada pasarela = new PasarelaSimulada(2);
        ServicioFacturacion servicio = servicio(pasarela);
        Factura factura = servicio.emitir(unaFactura());

        boolean cobrada = servicio.cobrar(factura);

        assertTrue(cobrada);
        assertEquals(3, pasarela.llamadas());
    }

    @Test
    void noCobraUnaFacturaSinEmitir() {
        ServicioFacturacion servicio = servicio(new PasarelaSimulada(0));
        assertThrows(IllegalStateException.class, () -> servicio.cobrar(unaFactura()));
    }
}
