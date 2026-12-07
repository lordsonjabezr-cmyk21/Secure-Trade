
package com.securetrade;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SecureTradeApplication {

    public static void main(String[] args) {
        SpringApplication.run(SecureTradeApplication.class, args);
    }
}
