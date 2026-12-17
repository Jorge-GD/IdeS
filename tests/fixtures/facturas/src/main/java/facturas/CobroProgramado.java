package facturas;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cobra cada noche las facturas emitidas que siguen pendientes. */
@Component
public class CobroProgramado {

    private final ServicioFacturacion servicio;
    private final RepositorioFacturas repositorio;

    public CobroProgramado(ServicioFacturacion servicio, RepositorioFacturas repositorio) {
        this.servicio = servicio;
        this.repositorio = repositorio;
    }

    @Scheduled(cron = "${facturas.cobro.cron}")
    public int ejecutarLote() {
        int cobradas = 0;
        for (Factura factura : repositorio.emitidas()) {
            if (servicio.cobrar(factura)) {
                cobradas++;
            }
        }
        return cobradas;
    }
}
