#!/bin/bash
# Dev only (compose.dev.yaml). The MySQL image creates MYSQL_DATABASE (the dev database)
# and MYSQL_USER; this adds the tests' database for the same user. The image runs it
# once, when the data volume is new (./dev deps reset to run it again).
set -euo pipefail
db="${TEST_DATABASE_NAME:-stempy_erp_test}"
mysql --protocol=socket -uroot -p"$MYSQL_ROOT_PASSWORD" <<SQL
CREATE DATABASE IF NOT EXISTS \`$db\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
GRANT ALL PRIVILEGES ON \`$db\`.* TO '$MYSQL_USER'@'%';
SQL
