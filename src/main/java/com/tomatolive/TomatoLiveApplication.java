package com.tomatolive;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
public class TomatoLiveApplication {

	public static void main(String[] args) {
		SpringApplication.run(TomatoLiveApplication.class, args);
	}

	// The old column only allows the old status names, so widen it.
	@org.springframework.context.annotation.Bean
	org.springframework.boot.ApplicationRunner widenStatusColumn(
			org.springframework.jdbc.core.JdbcTemplate jdbc) {
		return args -> jdbc.execute(
				"ALTER TABLE food_orders MODIFY status VARCHAR(20)");
	}

}
