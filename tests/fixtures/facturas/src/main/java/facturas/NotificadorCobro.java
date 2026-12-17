package facturas;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class NotificadorCobro {

    private final List<String> avisos = new ArrayList<>();

    public void avisar(Factura factura, boolean cobrada) {
        String texto = cobrada
                ? "Cobrada la factura " + factura.id()
                : "No se pudo cobrar la factura " + factura.id();
        avisos.add(texto);
    }

    public List<String> avisos() {
        return List.copyOf(avisos);
    }
}
