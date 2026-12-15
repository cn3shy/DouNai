-- DouNai v3：保存 ShyID 应用内身份。服务启动也会自动执行。
ALTER TABLE chat_users
  ADD COLUMN shyid_roles VARCHAR(255) NOT NULL DEFAULT 'USER';
