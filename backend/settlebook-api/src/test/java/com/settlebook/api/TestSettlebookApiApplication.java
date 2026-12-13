package com.settlebook.api;

import org.springframework.boot.SpringApplication;

public class TestSettlebookApiApplication {

	public static void main(String[] args) {
		SpringApplication.from(SettlebookApiApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
