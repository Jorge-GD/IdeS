package facturas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

@Repository
public class RepositorioFacturas {

    private final Map<String, Factura> porId = new LinkedHashMap<>();

    public Factura guardar(Factura factura) {
        porId.put(factura.id(), factura);
        return factura;
    }

    public List<Factura> porCliente(String cliente) {
        List<Factura> resultado = new ArrayList<>();
        for (Factura factura : porId.values()) {
            if (factura.cliente().equals(cliente)) {
                resultado.add(factura);
            }
        }
        return resultado;
    }

    public List<Factura> emitidas() {
        List<Factura> resultado = new ArrayList<>();
        for (Factura factura : porId.values()) {
            if (factura.estado() == Estado.EMITIDA) {
                resultado.add(factura);
            }
        }
        return resultado;
    }
}
