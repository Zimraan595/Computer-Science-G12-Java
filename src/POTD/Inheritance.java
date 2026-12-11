package POTD;

class Person
{
    private String name;
    private int age;
    private String address;

    public Person(String name, int age, String address) {
        this.name = name;
        this.age = age;
        this.address = address;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public int getAge() {
        return age;
    }

    public void setAge(int age) {
        this.age = age;
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = address;
    }

    @Override
    public String toString() {
        return "Person{" +
                "name='" + name + '\'' +
                ", age=" + age +
                ", address='" + address + '\'' +
                '}';
    }
}

// How can we make the Student class inherit from class Person?
class Student2 extends Person
{
    private int id;
    private double gpa;

    Student2(String name, int age, String address, int id, double gpa) {
        super(name, age, address);
        this.id = id;
        this.gpa = gpa;
    }

    public int getId()      { return id; }
    public double getGpa()  { return gpa; }

    public String toString()
    {
        return super.toString() + ", id " + id + ", GPA " + gpa;
    }
}

public class Inheritance
{
    public static void main(String[] args)
    {
        Student2 s = new Student2("Aditya", 34, "34 millrose ave", 7394, 11.9);
        System.out.println(s instanceof Student2);
        System.out.println(s instanceof Person);

        System.out.println(s);

    }
}
