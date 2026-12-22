package br.com.marcofonseca.cancelaoffline;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CancelaOfflineAplicacao {
    public static void main(String[] args) {
        SpringApplication.run(CancelaOfflineAplicacao.class, args);
    }
}
