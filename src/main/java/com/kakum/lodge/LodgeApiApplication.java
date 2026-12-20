package com.kakum.lodge;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@OpenAPIDefinition(info = @Info(title = "Kakum Lodge Cabins API", version = "1.0.0",
        description = "Front-desk API for cabins and bookings. Data is held in memory."))
public class LodgeApiApplication {
    public static void main(String[] args) {
        SpringApplication.run(LodgeApiApplication.class, args);
    }
}
