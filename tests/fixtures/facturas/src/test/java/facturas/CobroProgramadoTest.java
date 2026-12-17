package facturas;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class CobroProgramadoTest {

    private final Clock reloj = Clock.fixed(Instant.parse("2026-03-02T03:00:00Z"), ZoneOffset.UTC);
    private final RepositorioFacturas repositorio = new RepositorioFacturas();

    private CobroProgramado lote(PasarelaPago pasarela) {
        ServicioFacturacion servicio = new ServicioFacturacion(repositorio, pasarela, new CalculadorIva(),
                new NotificadorCobro(), reloj);
        return new CobroProgramado(servicio, repositorio);
    }

    private void emitir(String id, String cliente) {
        Factura factura = new Factura(id, cliente, TipoIva.GENERAL)
                .agregar(new LineaFactura("Licencia anual", 1, new BigDecimal("300.00")));
        new ServicioFacturacion(repositorio, new PasarelaSimulada(0), new CalculadorIva(),
                new NotificadorCobro(), reloj).emitir(factura);
    }

    @Test
    void cobraTodasLasFacturasEmitidas() {
        emitir("F-2026-010", "Talleres Norte");
        emitir("F-2026-011", "Pastelería Luna");
        assertEquals(2, lote(new PasarelaSimulada(0)).ejecutarLote());
    }

    @Test
    void sinFacturasEmitidasNoCobraNada() {
        assertEquals(0, lote(new PasarelaSimulada(0)).ejecutarLote());
    }
}
