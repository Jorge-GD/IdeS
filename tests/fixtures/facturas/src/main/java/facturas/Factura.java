package facturas;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public class Factura {

    private final String id;
    private final String cliente;
    private final TipoIva tipoIva;
    private final List<LineaFactura> lineas = new ArrayList<>();
    private Estado estado = Estado.BORRADOR;
    private BigDecimal total = BigDecimal.ZERO;
    private LocalDate fechaEmision;
    private LocalDate fechaCobro;

    public Factura(String id, String cliente, TipoIva tipoIva) {
        this.id = id;
        this.cliente = cliente;
        this.tipoIva = tipoIva;
    }

    public Factura agregar(LineaFactura linea) {
        lineas.add(linea);
        return this;
    }

    public BigDecimal base() {
        return lineas.stream()
                .map(LineaFactura::importe)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public String id() {
        return id;
    }

    public String cliente() {
        return cliente;
    }

    public TipoIva tipoIva() {
        return tipoIva;
    }

    public Estado estado() {
        return estado;
    }

    public BigDecimal total() {
        return total;
    }

    public void fijarTotal(BigDecimal nuevoTotal) {
        this.total = nuevoTotal;
    }

    public void marcarEmitida(LocalDate dia) {
        this.estado = Estado.EMITIDA;
        this.fechaEmision = dia;
    }

    public void marcarCobrada(LocalDate dia) {
        this.estado = Estado.COBRADA;
        this.fechaCobro = dia;
    }
}
