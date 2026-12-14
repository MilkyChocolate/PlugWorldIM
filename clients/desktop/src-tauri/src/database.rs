use sqlx::sqlite::SqliteConnectOptions;
use sqlx::{Connection, Row, SqliteConnection, TypeInfo, ValueRef};
use std::{path::PathBuf, time::Duration};

pub type Statement = (String, Vec<Option<String>>, Option<u64>);

fn account_path(root: PathBuf, account: &str) -> Result<PathBuf, String> {
    // UUID filenames prevent directory traversal/aliases and keep accounts apart.
    if account.len() != 36
        || !account.chars().enumerate().all(|(i, c)| {
            if [8, 13, 18, 23].contains(&i) {
                c == '-'
            } else {
                c.is_ascii_hexdigit()
            }
        })
    {
        return Err("Invalid account identity".into());
    }
    std::fs::create_dir_all(&root).map_err(|_| "Storage directory unavailable")?;
    Ok(root.join(format!("account-{}.sqlite", account.to_ascii_lowercase())))
}
pub async fn open(root: PathBuf, account: &str) -> Result<SqliteConnection, String> {
    let options = SqliteConnectOptions::new()
        .filename(account_path(root, account)?)
        .create_if_missing(true)
        .busy_timeout(Duration::from_secs(5));
    SqliteConnection::connect_with(&options)
        .await
        .map_err(|_| "Storage open failed".into())
}
pub async fn open_read_only(root: PathBuf, account: &str) -> Result<SqliteConnection, String> {
    // A brand new account reads its schema version before the first migration.
    let path = account_path(root.clone(), account)?;
    if !path.try_exists().map_err(|_| "Storage read open failed")? {
        open(root, account)
            .await?
            .close()
            .await
            .map_err(|_| "Storage close failed")?;
    }
    let options = SqliteConnectOptions::new()
        .filename(path)
        .read_only(true)
        .busy_timeout(Duration::from_secs(5));
    SqliteConnection::connect_with(&options)
        .await
        .map_err(|_| "Storage read open failed".into())
}

// The SDK emits one statement per step with all message data in bindings.
// In particular the WebView may not attach a second file or end our transaction.
fn accepts_sql(sql: &str, write: bool) -> bool {
    if sql.contains([';', '\0']) {
        return false;
    }
    let sql = sql.trim();
    if !write {
        return sql == "PRAGMA user_version" || sql.starts_with("SELECT ");
    }
    sql.strip_prefix("PRAGMA user_version=")
        .is_some_and(|version| version.parse::<i32>().is_ok_and(|n| n > 0))
        || matches!(
            sql,
            "ALTER TABLE user_events ADD COLUMN user_id TEXT"
                | "ALTER TABLE snapshots ADD COLUMN version INTEGER NOT NULL DEFAULT 0"
        )
        || [
            "CREATE TABLE ",
            "INSERT INTO ",
            "UPDATE ",
            "DELETE FROM ",
            "WITH RECURSIVE ",
        ]
        .iter()
        .any(|start| sql.starts_with(*start))
}

pub async fn transaction(
    connection: &mut SqliteConnection,
    statements: Vec<Statement>,
) -> Result<(), String> {
    if statements.iter().any(|(sql, _, _)| !accepts_sql(sql, true)) {
        return Err("Storage statement rejected".into());
    }
    let mut tx = connection
        .begin()
        .await
        .map_err(|_| "Transaction start failed")?;
    for (sql, binds, expected) in statements {
        let mut query = sqlx::query(&sql);
        for value in binds {
            query = query.bind(value);
        }
        match query.execute(&mut *tx).await {
            Ok(result) if expected.is_none() || expected == Some(result.rows_affected()) => (),
            _ => {
                tx.rollback()
                    .await
                    .map_err(|_| "Transaction rollback failed")?;
                return Err("Storage statement rejected".into());
            }
        }
    }
    tx.commit()
        .await
        .map_err(|_| "Transaction commit failed".into())
}
pub async fn query(
    connection: &mut SqliteConnection,
    sql: &str,
    binds: Vec<Option<String>>,
) -> Result<Vec<Vec<Option<String>>>, String> {
    if !accepts_sql(sql, false) {
        return Err("Storage query rejected".into());
    }
    // The product query command is read-only. SQLite query_only applies to this
    // connection; transaction commands open their own connection.
    sqlx::query("PRAGMA query_only=ON")
        .execute(&mut *connection)
        .await
        .map_err(|_| "Read-only setup failed")?;
    let mut query = sqlx::query(sql);
    for value in binds {
        query = query.bind(value);
    }
    let result = query.fetch_all(&mut *connection).await;
    sqlx::query("PRAGMA query_only=OFF")
        .execute(&mut *connection)
        .await
        .map_err(|_| "Read-only reset failed")?;
    let rows = result.map_err(|_| "Storage query rejected")?;
    rows.iter()
        .map(|row| {
            (0..row.len())
                .map(|i| {
                    let value = row
                        .try_get_raw(i)
                        .map_err(|_| "Storage result unavailable".to_string())?;
                    match value.type_info().name() {
                        "INTEGER" => row
                            .try_get::<Option<i64>, _>(i)
                            .map(|v| v.map(|n| n.to_string())),
                        _ => row.try_get::<Option<String>, _>(i),
                    }
                    .map_err(|_| "Storage result type rejected".to_string())
                })
                .collect()
        })
        .collect()
}
