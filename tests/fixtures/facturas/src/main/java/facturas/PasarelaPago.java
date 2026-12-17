package facturas;

import java.math.BigDecimal;

public interface PasarelaPago {

    boolean cobrar(String cliente, BigDecimal importe);
}
