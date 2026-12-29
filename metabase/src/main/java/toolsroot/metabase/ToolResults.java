package toolsroot.metabase;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** Builds MCP tool results with the protocol-level isError flag set correctly. */
final class ToolResults {

    private ToolResults() {
    }

    static CallToolResult ok(String text) {
        return CallToolResult.builder().addTextContent(text).isError(false).build();
    }

    static CallToolResult error(String text) {
        return CallToolResult.builder().addTextContent(text).isError(true).build();
    }
}
