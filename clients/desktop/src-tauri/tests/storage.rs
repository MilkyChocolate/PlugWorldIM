use plugworldim_desktop::database::{open, open_read_only, query, transaction, Statement};
use sqlx::Connection;

const USER: &str = "a0000000-0000-4000-8000-000000000001";
const OTHER: &str = "a0000000-0000-4000-8000-000000000002";

fn statement(sql: &str) -> Statement {
    (sql.into(), vec![], None)
}

// Runs separately after the desktop test harness serializes real SDK calls.
#[test]
#[ignore = "requires PWIM_TEST_SQL_FILE from the desktop test harness"]
fn sdk_transactions() {
    let path = std::env::var_os("PWIM_TEST_SQL_FILE").expect("missing SDK transaction file");
    let batches: Vec<Vec<Statement>> =
        serde_json::from_slice(&std::fs::read(path).unwrap()).unwrap();
    assert_eq!(batches.len(), 10);
    tauri::async_runtime::block_on(async {
        let root = tempfile::tempdir().unwrap();
        let mut db = open(root.path().into(), USER).await.unwrap();
        for (index, batch) in batches.into_iter().enumerate() {
            assert!(!batch.is_empty());
            transaction(&mut db, batch)
                .await
                .unwrap_or_else(|error| panic!("batch {index}: {error}"));
        }
        db.close().await.unwrap();
        let mut reader = open_read_only(root.path().into(), USER).await.unwrap();
        assert_eq!(
            query(&mut reader, "PRAGMA user_version", vec![])
                .await
                .unwrap()[0][0]
                .as_deref(),
            Some("4")
        );
        for (sql, value) in [
            ("SELECT cursor FROM user_cursor", "opaque3"),
            (
                "SELECT version FROM snapshots WHERE kind='conversation.changed'",
                "2",
            ),
            (
                "SELECT version FROM snapshots WHERE kind='friend.changed'",
                "1",
            ),
            ("SELECT COUNT(*) FROM membership_state", "1"),
            ("SELECT COUNT(user_id) FROM user_events", "1"),
            ("SELECT state FROM messages", "SENT"),
            ("SELECT COUNT(*) FROM snapshots", "2"),
        ] {
            let rows = query(&mut reader, sql, vec![]).await.unwrap();
            assert_eq!(rows, vec![vec![Some(value.to_string())]]);
        }
        reader.close().await.unwrap();
    });
}

#[test]
fn a_failed_event_or_stale_cursor_rolls_back_the_entire_page() {
    tauri::async_runtime::block_on(async {
        let root = tempfile::tempdir().unwrap();
        let mut db = open(root.path().into(), USER).await.unwrap();
        transaction(
            &mut db,
            vec![
                statement("CREATE TABLE messages(seq INTEGER UNIQUE, content TEXT)"),
                statement("CREATE TABLE user_cursor(cursor TEXT)"),
                statement("INSERT INTO user_cursor VALUES('opaque-A')"),
            ],
        )
        .await
        .unwrap();

        let insert = (
            "INSERT INTO messages VALUES(?,?)".into(),
            vec![
                Some(i64::MAX.to_string()),
                Some("'; COMMIT; -- 消息".into()),
            ],
            Some(1),
        );
        let advance = |from: &str| {
            (
                "UPDATE user_cursor SET cursor=? WHERE cursor=?".into(),
                vec![Some("opaque-B".into()), Some(from.into())],
                Some(1),
            )
        };
        for page in [
            vec![insert.clone(), advance("opaque-A"), insert.clone()],
            vec![insert.clone(), advance("stale")],
        ] {
            assert!(transaction(&mut db, page).await.is_err());
            assert!(query(&mut db, "SELECT seq FROM messages", vec![])
                .await
                .unwrap()
                .is_empty());
            assert_eq!(
                query(&mut db, "SELECT cursor FROM user_cursor", vec![])
                    .await
                    .unwrap()[0][0]
                    .as_deref(),
                Some("opaque-A")
            );
        }
        transaction(&mut db, vec![insert, advance("opaque-A")])
            .await
            .unwrap();
        db.close().await.unwrap();

        let mut reader = open_read_only(root.path().into(), USER).await.unwrap();
        let rows = query(
            &mut reader,
            "SELECT seq, content, cursor FROM messages, user_cursor",
            vec![],
        )
        .await
        .unwrap();
        assert_eq!(
            rows,
            vec![vec![
                Some(i64::MAX.to_string()),
                Some("'; COMMIT; -- 消息".to_string()),
                Some("opaque-B".to_string())
            ]]
        );
        reader.close().await.unwrap();
    });
}

#[test]
fn separate_files_and_read_only_queries_keep_accounts_isolated() {
    tauri::async_runtime::block_on(async {
        let root = tempfile::tempdir().unwrap();
        for invalid in [
            "",
            "../bad",
            "a0000000-0000-4000-8000-00000000000/",
            "a0000000000040008000000000000001",
        ] {
            assert!(open(root.path().into(), invalid).await.is_err());
            assert!(open_read_only(root.path().into(), invalid).await.is_err());
        }
        assert_eq!(std::fs::read_dir(root.path()).unwrap().count(), 0);

        let mut db = open(root.path().into(), USER).await.unwrap();
        transaction(
            &mut db,
            vec![
                statement("CREATE TABLE history(message TEXT)"),
                statement("INSERT INTO history VALUES(NULL)"),
                statement("PRAGMA user_version=2"),
            ],
        )
        .await
        .unwrap();
        for sql in [
            "COMMIT",
            "ATTACH DATABASE ':memory:' AS other",
            "UPDATE history SET message='changed'; COMMIT",
            "PRAGMA writable_schema=ON",
        ] {
            assert!(transaction(&mut db, vec![statement(sql)]).await.is_err());
        }
        db.close().await.unwrap();

        let mut first = open_read_only(root.path().into(), &USER.to_ascii_uppercase())
            .await
            .unwrap();
        let mut second = open_read_only(root.path().into(), OTHER).await.unwrap();
        assert_eq!(
            query(&mut first, "PRAGMA user_version", vec![])
                .await
                .unwrap()[0][0]
                .as_deref(),
            Some("2")
        );
        assert_eq!(
            query(&mut second, "PRAGMA user_version", vec![])
                .await
                .unwrap()[0][0]
                .as_deref(),
            Some("0")
        );
        assert!(query(&mut second, "SELECT message FROM history", vec![])
            .await
            .is_err());
        assert!(query(
            &mut first,
            "INSERT INTO history VALUES('write') RETURNING message",
            vec![]
        )
        .await
        .is_err());
        assert!(
            query(&mut first, "SELECT 1; ATTACH ':memory:' AS other", vec![])
                .await
                .is_err()
        );
        assert!(sqlx::query("DELETE FROM history")
            .execute(&mut first)
            .await
            .is_err());
        assert_eq!(
            query(&mut first, "SELECT message FROM history", vec![])
                .await
                .unwrap(),
            vec![vec![None]]
        );
        first.close().await.unwrap();
        second.close().await.unwrap();
        assert_eq!(std::fs::read_dir(root.path()).unwrap().count(), 2);
    });
}
