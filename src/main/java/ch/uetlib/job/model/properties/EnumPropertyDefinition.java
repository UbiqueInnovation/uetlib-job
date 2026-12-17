package ch.uetlib.job.model.properties;

import org.apache.commons.lang3.EnumUtils;

import java.util.Objects;
import java.util.Set;

final class EnumPropertyDefinition<T extends Enum<T>> extends AbstractJobPropertyDefinition<T> {

    private final Class<T> enumClass;

    EnumPropertyDefinition(
            final String key,
            final String description,
            final JobPropertyDefinitionGroup group,
            final T defaultValue) {
        super(
                key,
                description,
                group,
                false,
                Objects.requireNonNull(defaultValue),
                Set.of(defaultValue.getDeclaringClass().getEnumConstants()));
        this.enumClass = defaultValue.getDeclaringClass();
    }

    @Override
    public T decodeFromString(final String value) throws IllegalArgumentException {
        final var decoded = EnumUtils.getEnumIgnoreCase(enumClass, value);
        if (decoded == null) {
            throw new IllegalArgumentException(
                    "Unknown value %s for job property %s".formatted(value, key()));
        }
        return decoded;
    }

    @Override
    public String encodeFromString(final T value) {
        return value.name();
    }
}
