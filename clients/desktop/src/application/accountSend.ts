import { accountDatabase } from "../storage/database.js";
import { Repository } from "../../../shared/protocol-sdk/src/storage/repository.js";
import { SendStorageFailure } from "./send.js";
export function accountRepository(accountId: string): Repository {
  const db = accountDatabase(accountId);
  async function invoke<T>(request: Promise<T>) {
    try {
      return await request;
    } catch (error) {
      throw new SendStorageFailure(error);
    }
  }
  return new Repository({
    query: (sql, binds) => invoke(db.query(sql, binds)),
    transaction: (statements) => invoke(db.transaction(statements)),
  });
}
