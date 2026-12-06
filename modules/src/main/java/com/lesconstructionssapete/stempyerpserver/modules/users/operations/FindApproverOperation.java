package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.ApproverCandidate;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The user with this user number, as an approver in a company: their PIN and whether they may act there. */
public class FindApproverOperation implements Operation<FindApproverOperation.Input, Optional<ApproverCandidate>> {

  public record Input(String userNo, long companyId) {
  }

  private final UserAccountRepository accounts;

  public FindApproverOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public Optional<ApproverCandidate> execute(UnitOfWork uow, Input in) {
    return accounts.findApprover(uow, in.userNo(), in.companyId());
  }
}
