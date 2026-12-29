package toolsroot.metabase;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class MetabaseMcpServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(MetabaseMcpServerApplication.class, args);
    }
}
