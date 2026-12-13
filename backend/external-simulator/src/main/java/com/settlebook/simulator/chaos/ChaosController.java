package com.settlebook.simulator.chaos;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/sim/chaos")
public class ChaosController {

	private final ChaosControlState chaosState;

	public ChaosController(ChaosControlState chaosState) {
		this.chaosState = chaosState;
	}

	@GetMapping
	public ChaosControlState.ChaosSnapshot getState() {
		return chaosState.snapshot();
	}

	@PutMapping
	public ChaosControlState.ChaosSnapshot updateState(@RequestBody UpdateChaosRequest request) {
		return chaosState.configure(request.erpFailureMode(), request.failNextCount(), request.latencyMs());
	}

	@DeleteMapping
	public ChaosControlState.ChaosSnapshot resetState() {
		chaosState.reset();
		return chaosState.snapshot();
	}

	public record UpdateChaosRequest(
		ChaosControlState.FailureMode erpFailureMode,
		Integer failNextCount,
		Integer latencyMs
	) {
	}
}
