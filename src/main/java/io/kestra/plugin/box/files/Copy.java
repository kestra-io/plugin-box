package io.kestra.plugin.box.files;

import com.box.sdkgen.managers.files.CopyFileRequestBody;
import com.box.sdkgen.managers.files.CopyFileRequestBodyParentField;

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
    title = "Copy a Box file",
    description = """
        Copies a file to another Box folder. The copy receives a new file ID. Optionally renames it."""
)
@Plugin(
    examples = {
        @Example(
            title = "Copy a report into a shared folder.",
            full = true,
            code = """
                id: box_copy_file
                namespace: company.team

                tasks:
                  - id: copy
                    type: io.kestra.plugin.box.files.Copy
                    clientId: "{{ secret('BOX_CLIENT_ID') }}"
                    clientSecret: "{{ secret('BOX_CLIENT_SECRET') }}"
                    enterpriseId: "{{ secret('BOX_ENTERPRISE_ID') }}"
                    fileId: "123456789"
                    destinationFolderId: "987654321"
                    newName: "report-copy.csv"

                  - id: log_result
                    type: io.kestra.plugin.core.log.Log
                    message: "Copied file ID {{ outputs.copy.file.id }}"
                """
        )
    }
)
public class Copy extends AbstractBoxTask implements RunnableTask<Copy.Output> {

    @Schema(title = "File ID", description = """
        ID of the Box file to copy.""")
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> fileId;

    @Schema(title = "Destination folder ID", description = """
        ID of the destination folder. Use `0` for the root folder.""")
    @NotNull
    @PluginProperty(group = "destination")
    private Property<String> destinationFolderId;

    @Schema(title = "New name", description = """
        Optional name for the copied file. Leave unset to keep the source name. If that name is already taken in the destination folder, Box renames the copy, for example `report.txt` becomes `report (1).txt`.""")
    @PluginProperty(group = "destination")
    private Property<String> newName;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rFileId = runContext.render(fileId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("'fileId' is required"));
        var rDestinationFolderId = runContext.render(destinationFolderId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("'destinationFolderId' is required"));
        var rNewName = runContext.render(newName).as(String.class).orElse(null);

        var parent = new CopyFileRequestBodyParentField(rDestinationFolderId);
        var request = new CopyFileRequestBody.Builder(parent);
        if (rNewName != null && !rNewName.isBlank()) {
            request.name(rNewName);
        }

        var client = client(runContext);
        runContext.logger().info("Copying Box file {} to folder {}", rFileId, rDestinationFolderId);
        var file = client.getFiles().copyFile(rFileId, request.build());
        return Output.builder().file(BoxItem.of(file)).build();
    }

    @SuperBuilder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "File metadata", description = """
            Metadata of the copied file.""")
        private final BoxItem file;
    }
}
