package dev.secondpost;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ServerApplication {

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("migrate")) {
            Migration.run(System.getenv());
            return;
        }
        if (args.length == 2 && args[0].equals("create-tenant")) {
            String given = System.getenv("SECONDPOST_ADMIN_KEY");
            System.out.println(Migration.createTenant(System.getenv(), args[1])
                    .map(key -> given == null || given.isBlank()
                            ? "Key of the new tenant, shown only now: " + key
                            : "Tenant created with the given key.")
                    .orElse("The tenant exists already."));
            return;
        }
        SpringApplication.run(ServerApplication.class, args);
    }
}
