package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSignIn.SignedInEmployee;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSignIn.Store;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSignIn.Till;

/**
 * GET /pos/session's answer (docs/ARCHITECTURE.md §37.6): the sign-in's
 * answer without the token, as it stands now, for a till restoring a kept
 * POS session.
 */
public record PosSessionView(Instant expiresAt, long idleTimeoutSeconds, SignedInEmployee employee,
    Till workstation, Store store, long companyId) {
}
