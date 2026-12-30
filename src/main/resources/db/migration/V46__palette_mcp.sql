update user_setting set palette = 'MCP' where palette = 'ELTEX';
alter table user_setting alter column palette set default 'MCP';
