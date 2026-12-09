DELETE nc1 FROM node_calls nc1
JOIN node_calls nc2
  ON nc1.project_id = nc2.project_id
 AND nc1.caller_node_id = nc2.caller_node_id
 AND nc1.callee_node_id = nc2.callee_node_id
 AND nc1.id > nc2.id;

ALTER TABLE node_calls
    ADD UNIQUE KEY uk_node_calls_project_caller_callee (project_id, caller_node_id, callee_node_id);