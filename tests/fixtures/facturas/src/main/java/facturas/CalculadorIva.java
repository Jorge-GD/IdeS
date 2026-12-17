package facturas;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class CalculadorIva {

    public BigDecimal calcular(BigDecimal base, TipoIva tipo) {
        return base.multiply(tipo.porcentaje()).setScale(2, RoundingMode.HALF_UP);
    }

    public Map<TipoIva, BigDecimal> desglosar(List<Factura> facturas) {
        Map<TipoIva, BigDecimal> porTipo = new EnumMap<>(TipoIva.class);
        for (Factura factura : facturas) {
            BigDecimal iva = calcular(factura.base(), factura.tipoIva());
            porTipo.merge(factura.tipoIva(), iva, BigDecimal::add);
        }
        return porTipo;
    }
}
