package com.togi.api;

import org.springframework.boot.SpringApplication;

public class TestTogiApiApplication {

	public static void main(String[] args) {
		SpringApplication.from(TogiApiApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
