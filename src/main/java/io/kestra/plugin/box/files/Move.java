package io.kestra.plugin.box.files;

import com.box.sdkgen.managers.files.UpdateFileByIdRequestBody;
import com.box.sdkgen.managers.files.UpdateFileByIdRequestBodyParentField;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.box.AbstractBoxTask;
import io.kestra.plugin.box.models.BoxItem;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@SuperBuilder
@ToString
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
@Schema(
    title = "Move a Box file",
    description = """
        Moves a file to another Box folder without changing its file ID or version history. Optionally renames it."""
)
@Plugin(
    examples = {
        @Example(
            title = "Move a processed report to an archive folder.",
            full = true,
            code = """
                id: box_move_file
                namespace: company.team

                tasks:
                  - id: move
                    type: io.kestra.plugin.box.files.Move
                    clientId: "{{ secret('BOX_CLIENT_ID') }}"
                    clientSecret: "{{ secret('BOX_CLIENT_SECRET') }}"
                    enterpriseId: "{{ secret('BOX_ENTERPRISE_ID') }}"
                    fileId: "123456789"
                    destinationFolderId: "987654321"

                  - id: log_result
                    type: io.kestra.plugin.core.log.Log
                    message: "Moved {{ outputs.move.file.name }} ({{ outputs.move.file.id }})"
                """
        )
    }
)
public class Move extends AbstractBoxTask implements RunnableTask<Move.Output> {

    @Schema(title = "File ID", description = """
        ID of the Box file to move.""")
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> fileId;

    @Schema(title = "Destination folder ID", description = """
        ID of the destination folder. Use `0` for the root folder.""")
    @NotNull
    @PluginProperty(group = "destination")
    private Property<String> destinationFolderId;

    @Schema(title = "New name", description = """
        Optional new name for the moved file. Leave unset to keep the current name.""")
    @PluginProperty(group = "destination")
    private Property<String> newName;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rFileId = runContext.render(fileId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("'fileId' is required"));
        var rDestinationFolderId = runContext.render(destinationFolderId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("'destinationFolderId' is required"));
        var rNewName = runContext.render(newName).as(String.class).orElse(null);

        var parent = new UpdateFileByIdRequestBodyParentField.Builder()
            .id(rDestinationFolderId)
            .build();
        var request = new UpdateFileByIdRequestBody.Builder()
            .parent(parent);
        if (rNewName != null && !rNewName.isBlank()) {
            request.name(rNewName);
        }

        var client = client(runContext);
        runContext.logger().info("Moving Box file {} to folder {}", rFileId, rDestinationFolderId);
        var file = client.getFiles().updateFileById(rFileId, request.build());
        return Output.builder().file(BoxItem.of(file)).build();
    }

    @SuperBuilder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "File metadata", description = """
            Metadata of the moved file.""")
        private final BoxItem file;
    }
}
