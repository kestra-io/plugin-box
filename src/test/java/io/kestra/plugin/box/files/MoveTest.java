package io.kestra.plugin.box.files;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.box.sdkgen.client.BoxClient;
import com.box.sdkgen.managers.files.FilesManager;
import com.box.sdkgen.managers.files.UpdateFileByIdRequestBody;
import com.box.sdkgen.schemas.filefull.FileFull;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.core.runners.RunContextFactory;

import jakarta.inject.Inject;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@KestraTest
public class MoveTest {
    @Inject
    private RunContextFactory runContextFactory;

    @SuperBuilder
    @NoArgsConstructor
    public static class FakeMove extends Move {
        private BoxClient fakeClient;

        @Override
        protected BoxClient client(RunContext runContext) {
            return fakeClient;
        }
    }

    @Test
    void runMovesAndRenames() throws Exception {
        var file = mock(FileFull.class);
        when(file.getId()).thenReturn("42");
        when(file.getName()).thenReturn("archived.csv");

        var files = mock(FilesManager.class);
        when(files.updateFileById(eq("42"), any(UpdateFileByIdRequestBody.class))).thenReturn(file);
        var client = mock(BoxClient.class);
        when(client.getFiles()).thenReturn(files);

        var output = FakeMove.builder()
            .fakeClient(client)
            .fileId(Property.ofValue("42"))
            .destinationFolderId(Property.ofValue("archive-folder"))
            .newName(Property.ofValue("archived.csv"))
            .build()
            .run(runContextFactory.of());

        assertThat(output.getFile().getId(), is("42"));
        assertThat(output.getFile().getName(), is("archived.csv"));
        verify(files).updateFileById(eq("42"), argThat((UpdateFileByIdRequestBody body) ->
            "archive-folder".equals(body.getParent().getId()) &&
                "archived.csv".equals(body.getName())));
    }

    @Test
    void runCanKeepTheCurrentName() throws Exception {
        var file = mock(FileFull.class);
        when(file.getId()).thenReturn("42");

        var files = mock(FilesManager.class);
        when(files.updateFileById(eq("42"), any(UpdateFileByIdRequestBody.class))).thenReturn(file);
        var client = mock(BoxClient.class);
        when(client.getFiles()).thenReturn(files);

        FakeMove.builder()
            .fakeClient(client)
            .fileId(Property.ofValue("42"))
            .destinationFolderId(Property.ofValue("archive-folder"))
            .build()
            .run(runContextFactory.of());

        verify(files).updateFileById(eq("42"), argThat((UpdateFileByIdRequestBody body) ->
            "archive-folder".equals(body.getParent().getId()) && body.getName() == null));
    }

    @Test
    void runFailsWithoutDestinationFolderBeforeCallingBox() {
        var client = mock(BoxClient.class);

        var task = FakeMove.builder()
            .fakeClient(client)
            .fileId(Property.ofValue("42"))
            .build();

        var exception = assertThrows(IllegalArgumentException.class, () -> task.run(runContextFactory.of()));
        assertThat(exception.getMessage(), is("'destinationFolderId' is required"));
        verifyNoInteractions(client);
    }

    @Test
    void runTreatsANewNameRenderedEmptyAsUnset() throws Exception {
        var files = mock(FilesManager.class);
        when(files.updateFileById(eq("42"), any(UpdateFileByIdRequestBody.class))).thenReturn(mock(FileFull.class));
        var client = mock(BoxClient.class);
        when(client.getFiles()).thenReturn(files);

        FakeMove.builder()
            .fakeClient(client)
            .fileId(Property.ofValue("42"))
            .destinationFolderId(Property.ofValue("archive-folder"))
            .newName(Property.ofExpression("{{ name }}"))
            .build()
            .run(runContextFactory.of(Map.of("name", "")));

        verify(files).updateFileById(eq("42"), argThat((UpdateFileByIdRequestBody body) -> body.getName() == null));
    }
}
