package facturas;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Prueba de integración: el lote nocturno con la pasarela caída. Solo la corre «mvn verify». */
class CobroProgramadoIT {

    private final Clock reloj = Clock.fixed(Instant.parse("2026-03-02T03:00:00Z"), ZoneOffset.UTC);

    @Test
    void loteConPasarelaCaida() {
        RepositorioFacturas repositorio = new RepositorioFacturas();
        PasarelaSimulada pasarela = new PasarelaSimulada(99);
        ServicioFacturacion servicio = new ServicioFacturacion(repositorio, pasarela, new CalculadorIva(),
                new NotificadorCobro(), reloj);
        servicio.emitir(new Factura("F-2026-020", "Talleres Norte", TipoIva.GENERAL)
                .agregar(new LineaFactura("Soporte", 1, new BigDecimal("80.00"))));

        int cobradas = new CobroProgramado(servicio, repositorio).ejecutarLote();

        assertEquals(0, cobradas);
        assertEquals(1, pasarela.llamadas());
    }
}
