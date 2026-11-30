-- Optional: the Java server creates and upgrades all of this automatically when it starts.
-- You can also import this file in phpMyAdmin (http://localhost/phpmyadmin) -> Import.
-- The starter routes (Bulacan / Caloocan) and the admin account are added by the Java server on its first run.
CREATE DATABASE IF NOT EXISTS routeph CHARACTER SET utf8mb4;
USE routeph;

CREATE TABLE IF NOT EXISTS users (
  id INT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  email VARCHAR(150) NOT NULL UNIQUE,
  password_hash VARCHAR(128) NOT NULL,
  salt VARCHAR(64) NOT NULL,
  verified TINYINT(1) NOT NULL DEFAULT 0,
  seen_advisory INT NOT NULL DEFAULT 0,
  role VARCHAR(10) NOT NULL DEFAULT 'user',      -- 'user' or 'admin'
  banned TINYINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS otp_codes (
  id INT AUTO_INCREMENT PRIMARY KEY,
  email VARCHAR(150) NOT NULL,
  code_hash VARCHAR(64) NOT NULL,
  expires_at DATETIME NOT NULL,
  attempts INT NOT NULL DEFAULT 0,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  INDEX (email)
);

CREATE TABLE IF NOT EXISTS comments (
  id INT AUTO_INCREMENT PRIMARY KEY,
  user_id INT NOT NULL,
  destination VARCHAR(50) NOT NULL,
  route_no INT NOT NULL,
  text TEXT NOT NULL,
  edited TINYINT NOT NULL DEFAULT 0,
  status VARCHAR(10) NOT NULL DEFAULT 'active',   -- 'active' or 'removed' (by the admin)
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS replies (
  id INT AUTO_INCREMENT PRIMARY KEY,
  comment_id INT NOT NULL,
  user_id INT NOT NULL,
  text TEXT NOT NULL,
  is_read TINYINT(1) NOT NULL DEFAULT 0,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (comment_id) REFERENCES comments(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS comment_likes (
  id INT AUTO_INCREMENT PRIMARY KEY,
  comment_id INT NOT NULL,
  user_id INT NOT NULL,
  is_read TINYINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uq_like (comment_id, user_id),
  FOREIGN KEY (comment_id) REFERENCES comments(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS comment_reports (
  id INT AUTO_INCREMENT PRIMARY KEY,
  comment_id INT NOT NULL,
  user_id INT NOT NULL,
  reason VARCHAR(40) NOT NULL,
  status VARCHAR(10) NOT NULL DEFAULT 'open',      -- 'open', 'kept' or 'resolved'
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uq_report (comment_id, user_id),
  FOREIGN KEY (comment_id) REFERENCES comments(id) ON DELETE CASCADE,
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

-- Updates posted from the admin "Updates" tab (service advisory / route change / general update)
CREATE TABLE IF NOT EXISTS advisories (
  id INT AUTO_INCREMENT PRIMARY KEY,
  title VARCHAR(150) NOT NULL,
  body TEXT NOT NULL,            -- short line shown on the notification card
  details TEXT NULL,             -- full text shown when the update is opened
  routes VARCHAR(255) NULL,      -- affected routes, e.g. 'Bulacan:1,Caloocan:2'
  type VARCHAR(20) NOT NULL DEFAULT 'advisory',
  effective_from DATE NULL,
  show_banner TINYINT NOT NULL DEFAULT 1,
  notify TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

-- Routes are edited by the admin (Routes tab)
CREATE TABLE IF NOT EXISTS destinations (
  id INT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(50) NOT NULL UNIQUE,
  sort_order INT NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS routes (
  id INT AUTO_INCREMENT PRIMARY KEY,
  destination_id INT NOT NULL,
  route_no INT NOT NULL,
  title VARCHAR(100) NOT NULL,
  summary VARCHAR(255) NOT NULL DEFAULT '',
  FOREIGN KEY (destination_id) REFERENCES destinations(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS route_steps (
  id INT AUTO_INCREMENT PRIMARY KEY,
  route_id INT NOT NULL,
  step_no INT NOT NULL,
  instruction VARCHAR(255) NOT NULL,
  transport VARCHAR(12) NOT NULL,                  -- train, walk, bus, jeep, tricycle, ebike
  lat DOUBLE NOT NULL,
  lng DOUBLE NOT NULL,
  FOREIGN KEY (route_id) REFERENCES routes(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS search_history (
  id INT AUTO_INCREMENT PRIMARY KEY,
  user_id INT NOT NULL,
  origin VARCHAR(255),
  destination VARCHAR(50) NOT NULL,
  route_no INT,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

-- If the tables already existed from an older version, add the newer columns (safe to run many times on XAMPP/MariaDB).
ALTER TABLE users ADD COLUMN IF NOT EXISTS seen_advisory INT NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN IF NOT EXISTS role VARCHAR(10) NOT NULL DEFAULT 'user';
ALTER TABLE users ADD COLUMN IF NOT EXISTS banned TINYINT NOT NULL DEFAULT 0;
ALTER TABLE comments ADD COLUMN IF NOT EXISTS edited TINYINT NOT NULL DEFAULT 0;
ALTER TABLE comments ADD COLUMN IF NOT EXISTS status VARCHAR(10) NOT NULL DEFAULT 'active';
ALTER TABLE advisories ADD COLUMN IF NOT EXISTS details TEXT NULL;
ALTER TABLE advisories ADD COLUMN IF NOT EXISTS routes VARCHAR(255) NULL;
ALTER TABLE advisories ADD COLUMN IF NOT EXISTS type VARCHAR(20) NOT NULL DEFAULT 'advisory';
ALTER TABLE advisories ADD COLUMN IF NOT EXISTS effective_from DATE NULL;
ALTER TABLE advisories ADD COLUMN IF NOT EXISTS show_banner TINYINT NOT NULL DEFAULT 1;
ALTER TABLE advisories ADD COLUMN IF NOT EXISTS notify TINYINT NOT NULL DEFAULT 1;

INSERT INTO advisories(title, body, details, routes) SELECT 'Road Closure Advisory', 'Route Closure Advisory: Road Closure and Alternative Routes Due to Ongoing Road Repairs', 'Attention, users Please be advised that Route 1 in Meycauayan, Bulacan, will be temporarily unavailable due to ongoing road repairs. Drivers are advised to use alternative routes until further notice.', 'Bulacan:1' WHERE NOT EXISTS (SELECT 1 FROM advisories);
UPDATE advisories SET details='Attention, users Please be advised that Route 1 in Meycauayan, Bulacan, will be temporarily unavailable due to ongoing road repairs. Drivers are advised to use alternative routes until further notice.', routes='Bulacan:1' WHERE details IS NULL;

-- Make an existing user an admin (instead of using the admin account from config.properties):
-- UPDATE users SET role='admin', verified=1 WHERE email='you@gmail.com';
