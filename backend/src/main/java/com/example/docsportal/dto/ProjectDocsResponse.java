package com.example.docsportal.dto;

import java.util.ArrayList;
import java.util.List;

public record ProjectDocsResponse(
        long projectId,
        int totalDocs,
        List<TreeNode> tree
) {
    public static final class TreeNode {
        private final String name;
        private final String path;
        private final String type;
        private final Long id;
        private final String docId;
        private final String title;
        private final List<TreeNode> children = new ArrayList<>();

        private TreeNode(String name, String path, String type, Long id, String docId, String title) {
            this.name = name;
            this.path = path;
            this.type = type;
            this.id = id;
            this.docId = docId;
            this.title = title;
        }

        public static TreeNode folder(String name, String path) {
            return new TreeNode(name, path, "folder", null, null, null);
        }

        public static TreeNode file(String name, String path, long id, String docId, String title) {
            return new TreeNode(name, path, "file", id, docId, title);
        }

        public String getName() { return name; }
        public String getPath() { return path; }
        public String getType() { return type; }
        public Long getId() { return id; }
        public String getDocId() { return docId; }
        public String getTitle() { return title; }
        public List<TreeNode> getChildren() { return children; }
    }
}