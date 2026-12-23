package net.explorviz.landscape.repository;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import java.util.stream.Collectors;
import net.explorviz.landscape.api.v3.model.FileDetailedDto;
import net.explorviz.landscape.api.v3.model.FileDetailedDto.ClazzDto;
import net.explorviz.landscape.api.v3.model.FileDetailedDto.DependencyDto;
import net.explorviz.landscape.api.v3.model.FileDetailedDto.FieldDto;
import net.explorviz.landscape.api.v3.model.FileDetailedDto.FunctionDto;
import net.explorviz.landscape.ogm.Clazz;
import net.explorviz.landscape.ogm.Dependency;
import net.explorviz.landscape.ogm.DependencyDeclaration;
import net.explorviz.landscape.ogm.Field;
import net.explorviz.landscape.ogm.FileRevision;
import net.explorviz.landscape.ogm.Function;
import net.explorviz.landscape.util.RepositoryFileUrlBuilder;

@ApplicationScoped
public class FileDetailedMapper {

  public FileDetailedDto map(final FileDetailedContext context) {
    return map(context, null);
  }

  public FileDetailedDto map(final FileDetailedContext context, final String requestedCommitHash) {
    final FileRevision fileRevision = context.fileRevision();
    final String commitHashForUrl =
        requestedCommitHash != null && !requestedCommitHash.isBlank()
            ? requestedCommitHash
            : context.commitHash();
    final String fileUrl =
        RepositoryFileUrlBuilder.buildFileUrl(
                context.remoteUrl(), commitHashForUrl, context.fqn(), context.repositoryName())
            .orElse(null);

    return new FileDetailedDto(
        fileRevision.getName(),
        fileRevision.getLanguage(),
        fileRevision.getPackageName(),
        List.copyOf(fileRevision.getImportNames()),
        fileRevision.getAddedLines(),
        fileRevision.getModifiedLines(),
        fileRevision.getDeletedLines(),
        fileRevision.getMetrics(),
        fileRevision.getClasses().stream().map(this::mapClazz).collect(Collectors.toList()),
        fileRevision.getFunctions().stream().map(this::mapFunction).collect(Collectors.toList()),
        fileUrl,
        fileRevision.getDependencies().stream()
            .map(this::mapDependency)
            .collect(Collectors.toList()));
  }

  private DependencyDto mapDependency(final DependencyDeclaration declaration) {
    final Dependency dependency = declaration.getDependency();
    return new DependencyDto(
        dependency.getName(),
        dependency.getVersionSpecifier(),
        declaration.getLine(),
        dependency.isAi(),
        dependency.getLibrary(),
        dependency.getAiCategories());
  }

  private ClazzDto mapClazz(final Clazz clazz) {
    return new ClazzDto(
        clazz.getName(),
        clazz.getType() != null ? clazz.getType().name() : null,
        clazz.getMetrics(),
        // Unknown functions were not found in the class by the analysis, only called.
        clazz.getFunctions().stream()
            .filter(function -> !function.isUnknown())
            .map(this::mapFunction)
            .collect(Collectors.toList()),
        clazz.getFields().stream().map(this::mapField).collect(Collectors.toList()),
        clazz.getInnerClasses().stream().map(this::mapClazz).collect(Collectors.toList()),
        List.copyOf(clazz.getSuperclassFqns()));
  }

  private FunctionDto mapFunction(final Function function) {
    return new FunctionDto(function.getName(), function.getReturnType(), function.getMetrics());
  }

  private FieldDto mapField(final Field field) {
    return new FieldDto(field.getName(), field.getType());
  }
}
