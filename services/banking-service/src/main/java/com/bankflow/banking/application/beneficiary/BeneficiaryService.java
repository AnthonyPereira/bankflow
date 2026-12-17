package com.bankflow.banking.application.beneficiary;

import com.bankflow.banking.application.account.exception.CustomerNotReadyException;
import com.bankflow.banking.application.beneficiary.exception.BeneficiaryAccountNotFoundException;
import com.bankflow.banking.application.beneficiary.exception.BeneficiaryAlreadyExistsException;
import com.bankflow.banking.application.beneficiary.exception.BeneficiaryLimitReachedException;
import com.bankflow.banking.domain.account.AccountRepository;
import com.bankflow.banking.domain.account.AccountStatus;
import com.bankflow.banking.domain.beneficiary.Beneficiary;
import com.bankflow.banking.domain.beneficiary.BeneficiaryRepository;
import com.bankflow.banking.domain.beneficiary.exception.BeneficiaryNotFoundException;
import com.bankflow.banking.domain.customer.CustomerRef;
import com.bankflow.banking.domain.customer.CustomerRefRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Carnet de bénéficiaires d'un client. L'IBAN visé doit être celui d'un compte actif de la banque,
 * quel qu'en soit le titulaire.
 */
@Service
public class BeneficiaryService {

    /** Au plus ce nombre de bénéficiaires par client. */
    public static final int MAX_PER_CUSTOMER = 20;

    private final BeneficiaryRepository beneficiaries;
    private final CustomerRefRepository customerRefs;
    private final AccountRepository accounts;
    private final Clock clock;

    BeneficiaryService(
            BeneficiaryRepository beneficiaries,
            CustomerRefRepository customerRefs,
            AccountRepository accounts,
            Clock clock) {
        this.beneficiaries = beneficiaries;
        this.customerRefs = customerRefs;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Beneficiary> list(UUID userId) {
        return beneficiaries.findByCustomerIdOrderByLabelAscIdAsc(
                requireCustomer(userId).getCustomerId());
    }

    @Transactional
    public Beneficiary create(UUID userId, String label, String iban) {
        var customer = requireCustomer(userId);
        if (beneficiaries.countByCustomerId(customer.getCustomerId()) >= MAX_PER_CUSTOMER) {
            throw new BeneficiaryLimitReachedException();
        }
        requireActiveAccount(iban);
        var beneficiary =
                Beneficiary.create(customer.getCustomerId(), label, iban, clock.instant());
        // La contrainte unique tranche en base : deux créations simultanées ne dupliquent pas
        if (!beneficiaries.insertIfAbsent(beneficiary)) {
            throw new BeneficiaryAlreadyExistsException();
        }
        return beneficiary;
    }

    @Transactional
    public Beneficiary update(UUID userId, UUID beneficiaryId, String label, String iban) {
        var customer = requireCustomer(userId);
        var beneficiary = requireOwned(customer.getCustomerId(), beneficiaryId);
        requireActiveAccount(iban);
        if (beneficiaries.existsByCustomerIdAndIbanAndIdNot(
                customer.getCustomerId(), iban, beneficiaryId)) {
            throw new BeneficiaryAlreadyExistsException();
        }
        beneficiary.update(label, iban, clock.instant());
        return beneficiary;
    }

    @Transactional
    public void delete(UUID userId, UUID beneficiaryId) {
        var customer = requireCustomer(userId);
        beneficiaries.delete(requireOwned(customer.getCustomerId(), beneficiaryId));
    }

    private CustomerRef requireCustomer(UUID userId) {
        return customerRefs.findByUserId(userId).orElseThrow(CustomerNotReadyException::new);
    }

    private Beneficiary requireOwned(UUID customerId, UUID beneficiaryId) {
        return beneficiaries
                .findById(beneficiaryId)
                .filter(found -> found.belongsTo(customerId))
                .orElseThrow(BeneficiaryNotFoundException::new);
    }

    private void requireActiveAccount(String iban) {
        if (accounts.findIdByAccountNumberAndStatus(iban, AccountStatus.ACTIVE).isEmpty()) {
            throw new BeneficiaryAccountNotFoundException();
        }
    }
}
