package com.bankflow.banking.api.beneficiary;

import com.bankflow.banking.api.beneficiary.dto.BeneficiaryResponse;
import com.bankflow.banking.api.beneficiary.dto.CreateBeneficiaryRequest;
import com.bankflow.banking.api.beneficiary.dto.UpdateBeneficiaryRequest;
import com.bankflow.banking.api.security.JwtActors;
import com.bankflow.banking.application.beneficiary.BeneficiaryService;
import com.bankflow.banking.domain.transaction.Actor;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/beneficiaries")
class BeneficiaryController {

    private final BeneficiaryService beneficiaryService;

    BeneficiaryController(BeneficiaryService beneficiaryService) {
        this.beneficiaryService = beneficiaryService;
    }

    @GetMapping
    List<BeneficiaryResponse> listBeneficiaries(@AuthenticationPrincipal Jwt jwt) {
        return beneficiaryService.list(clientFrom(jwt).userId()).stream()
                .map(BeneficiaryResponse::createFrom)
                .toList();
    }

    @PostMapping
    ResponseEntity<BeneficiaryResponse> createBeneficiary(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateBeneficiaryRequest request) {
        var beneficiary =
                beneficiaryService.create(
                        clientFrom(jwt).userId(), request.label(), request.iban());
        var location =
                ServletUriComponentsBuilder.fromCurrentContextPath()
                        .path("/beneficiaries/{id}")
                        .buildAndExpand(beneficiary.getId())
                        .toUri();
        return ResponseEntity.created(location).body(BeneficiaryResponse.createFrom(beneficiary));
    }

    @PutMapping("/{id}")
    BeneficiaryResponse updateBeneficiary(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @Valid @RequestBody UpdateBeneficiaryRequest request) {
        var beneficiary =
                beneficiaryService.update(
                        clientFrom(jwt).userId(), id, request.label(), request.iban());
        return BeneficiaryResponse.createFrom(beneficiary);
    }

    @DeleteMapping("/{id}")
    ResponseEntity<Void> deleteBeneficiary(
            @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        beneficiaryService.delete(clientFrom(jwt).userId(), id);
        return ResponseEntity.noContent().build();
    }

    /** Le carnet de bénéficiaires est un espace strictement personnel : un admin est refusé. */
    private static Actor clientFrom(Jwt jwt) {
        var actor = JwtActors.createFrom(jwt);
        if (actor.isAdmin()) {
            throw new AccessDeniedException("Les bénéficiaires sont réservés aux clients.");
        }
        return actor;
    }
}
