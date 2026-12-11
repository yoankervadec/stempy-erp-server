package com.lesconstructionssapete.stempyerpserver.platform.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * UnitOfWork.afterCommit (docs/ARCHITECTURE.md §9): actions run once the
 * commit has happened, never for a rollback or a savepoint that rolled back.
 * No database: the connection only records what it was asked.
 */
class UnitOfWorkAfterCommitTest {

  private final List<String> log = new ArrayList<>();

  /** A connection that logs commit and a full rollback, and accepts everything else. */
  private Connection connection() {
    return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Connection.class },
        (proxy, method, args) -> {
          if (args == null && List.of("commit", "rollback").contains(method.getName())) {
            log.add(method.getName()); // not rollback(savepoint)
          }
          return method.getReturnType() == boolean.class ? false : null;
        });
  }

  @Test
  void actionsRunAfterTheCommitInOrder() {
    try (UnitOfWork uow = new UnitOfWork(connection())) {
      uow.afterCommit(() -> log.add("first"));
      uow.afterCommit(() -> log.add("second"));
      assertEquals(List.of(), log);
      uow.commit();
    }
    assertEquals(List.of("commit", "first", "second"), log);
  }

  @Test
  void aFailingActionLeavesTheOthersAndTheCommit() {
    try (UnitOfWork uow = new UnitOfWork(connection())) {
      uow.afterCommit(() -> {
        throw new IllegalStateException("boom");
      });
      uow.afterCommit(() -> log.add("after"));
      uow.commit();
    }
    assertEquals(List.of("commit", "after"), log);
  }

  @Test
  void nothingRunsForARollbackNorAnUncommittedClose() {
    try (UnitOfWork uow = new UnitOfWork(connection())) {
      uow.afterCommit(() -> log.add("action"));
      uow.rollback();
    }
    try (UnitOfWork uow = new UnitOfWork(connection())) {
      uow.afterCommit(() -> log.add("action"));
    }
    assertEquals(List.of("rollback", "rollback"), log);
  }

  @Test
  void aSavepointThatRollsBackDropsItsActionsOnly() {
    try (UnitOfWork uow = new UnitOfWork(connection())) {
      uow.afterCommit(() -> log.add("kept"));
      assertThrows(IllegalStateException.class, () -> uow.runInSavepoint(() -> {
        uow.afterCommit(() -> log.add("dropped"));
        throw new IllegalStateException("refused");
      }));
      uow.runInSavepoint(() -> uow.afterCommit(() -> log.add("savepoint kept")));
      uow.commit();
    }
    assertEquals(List.of("commit", "kept", "savepoint kept"), log);
  }

  @Test
  void anActionCannotBeAddedOnceCommitted() {
    try (UnitOfWork uow = new UnitOfWork(connection())) {
      uow.commit();
      assertThrows(IllegalStateException.class, () -> uow.afterCommit(() -> {
      }));
    }
  }
}
