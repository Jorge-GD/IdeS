package facturas;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

/** Emite y cobra facturas. El cobro pasa por la pasarela de pago. */
@Service
public class ServicioFacturacion {

    private final RepositorioFacturas repositorio;
    private final PasarelaPago pasarela;
    private final CalculadorIva calculador;
    private final NotificadorCobro notificador;
    private final Clock reloj;

    public ServicioFacturacion(RepositorioFacturas repositorio, PasarelaPago pasarela,
                               CalculadorIva calculador, NotificadorCobro notificador, Clock reloj) {
        this.repositorio = repositorio;
        this.pasarela = pasarela;
        this.calculador = calculador;
        this.notificador = notificador;
        this.reloj = reloj;
    }

    public Factura emitir(Factura factura) {
        BigDecimal base = factura.base();
        BigDecimal iva = calculador.calcular(base, factura.tipoIva());
        factura.fijarTotal(base.add(iva));
        factura.marcarEmitida(LocalDate.now(reloj));
        return repositorio.guardar(factura);
    }

    public boolean cobrar(Factura factura) {
        if (factura.estado() != Estado.EMITIDA) {
            throw new IllegalStateException("La factura " + factura.id() + " no está emitida");
        }
        boolean cobrada = pasarela.cobrar(factura.cliente(), factura.total());
        if (cobrada) {
            factura.marcarCobrada(LocalDate.now(reloj));
            repositorio.guardar(factura);
        }
        notificador.avisar(factura, cobrada);
        return cobrada;
    }

    public BigDecimal pendienteDeCobro(String cliente) {
        return repositorio.porCliente(cliente).stream()
                .filter(factura -> factura.estado() == Estado.EMITIDA)
                .map(Factura::total)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
