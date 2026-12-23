package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.QuoteQuery;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.QuoteRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The company's saved quotes, newest first, one more than the limit when
 * there are more (docs/ARCHITECTURE.md §33.8, §33.15 step 9c).
 */
public class ListQuotesOperation implements Operation<QuoteQuery, List<QuoteRow>> {

  private final PosCartRepository carts;

  public ListQuotesOperation(PosCartRepository carts) {
    this.carts = carts;
  }

  @Override
  public List<QuoteRow> execute(UnitOfWork uow, QuoteQuery in) {
    return carts.quotes(uow, in);
  }
}
