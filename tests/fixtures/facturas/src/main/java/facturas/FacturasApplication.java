package facturas;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FacturasApplication {

    public static void main(String[] args) {
        SpringApplication.run(FacturasApplication.class, args);
    }
}
